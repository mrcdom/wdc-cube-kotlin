package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** A host makes no more sessions than its limit ([RemoteApplicationRegistry.maxSessions]), even when asked at once. */
class SessionCapacityTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    private val registry = RemoteHosting(TEST_SECURITY) { _, id -> TestRemoteApplication(id) }.withLimits(2, -1).registry()

    @AfterTest
    fun release() = registry.applications().forEach { it.release() }

    @Test
    fun pastItsLimit_theHostMakesNoSession_butStillHasTheOnesItMade_andMakesOneWhenAPlaceIsFree() {
        val first = registry.getOrCreate("first", emptyMap())
        registry.getOrCreate("second", emptyMap())
        assertTrue(registry.isFull)

        val refused = assertFailsWith<CapacityExceededException> { registry.getOrCreate("third", emptyMap()) }
        assertEquals(2, refused.maxSessions)
        assertNull(registry.get("third"), "the registry keeps no session it refused")
        // a session it has is no new one
        assertSame(first, registry.getOrCreate("first", emptyMap()))

        first.release()
        assertFalse(registry.isFull)
        registry.getOrCreate("third", emptyMap())
        assertTrue(registry.isFull)
    }

    @Test
    fun sessionsAskedForAtOnce_areMadeUpToTheLimit_andNoMore() {
        val wide = RemoteHosting(TEST_SECURITY) { _, id -> TestRemoteApplication(id) }.withLimits(5, -1).registry()
        val pool = Executors.newFixedThreadPool(16)
        val go = CountDownLatch(1)
        try {
            val asked = (1..64).map { n ->
                pool.submit<Boolean> {
                    go.await()
                    try {
                        wide.getOrCreate("session-$n", emptyMap())
                        true
                    } catch (full: CapacityExceededException) {
                        false
                    }
                }
            }
            go.countDown()
            assertEquals(5, asked.count { it.get(10, TimeUnit.SECONDS) })
            assertEquals(5, wide.activeSessionCount)
        } finally {
            pool.shutdownNow()
            wide.applications().forEach { it.release() }
        }
    }

    @Test
    fun withNoLimit_theHostIsNeverFull() {
        val open = RemoteHosting(TEST_SECURITY) { _, id -> TestRemoteApplication(id) }.registry()
        try {
            repeat(10) { open.getOrCreate("session-$it", emptyMap()) }
            assertFalse(open.isFull)
        } finally {
            open.applications().forEach { it.release() }
        }
    }

    /** A session whose user may sign in: then it outlives its connection. */
    private class SigningInApplication(id: String) : TestRemoteApplication(id) {
        @Volatile
        var signedIn = false

        override fun keepsSessionWithoutConnection() = signedIn
    }

    @Test
    fun aSessionWaitingForItsClient_isReleasedPastTheWait_butOneSignedInMeanwhile_getsItsWholeLife() {
        val waits = RemoteHosting(TEST_SECURITY) { _, id -> SigningInApplication(id) }.withLimits(3, -1).registry()
        try {
            val anonymous = waits.getOrCreate("anonymous", emptyMap())
            val signingIn = waits.getOrCreate("signing-in", emptyMap()) as SigningInApplication
            // both sockets closed: each waits for its client
            anonymous.remote.shortenLife()
            signingIn.remote.shortenLife()
            // a sign-in that ran when the socket dropped ends now
            signingIn.signedIn = true

            val pastTheWait = System.currentTimeMillis() + RemoteApplicationSupport.GRACE_AFTER_DROP.inWholeMilliseconds + 1_000
            waits.removeExpireds(pastTheWait)
            assertNull(waits.get("anonymous"))
            assertSame(signingIn, waits.get("signing-in"))
            assertFalse(signingIn.remote.isExpired(pastTheWait), "the life of a session that outlives its connection")
        } finally {
            waits.applications().forEach { it.release() }
        }
    }
}
