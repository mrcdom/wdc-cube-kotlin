package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.Scope
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** What every remote application shares: its making, its host, its release once, and the key its ids are signed with. */
class RemoteHostingTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    private class PageScope : Scope() {
        companion object {
            const val CLASS_ID = "0123456789ab"
        }
    }

    private class HostedApp(id: String, private val hosting: RemoteHosting<HostedApp>) :
        CubeApplication(listOf(TEST_ROOT)), RemoteApplication {

        @Volatile
        var releases = 0

        override val remote = hosting.attach(this, id, content = PageScope())

        init {
            useHost(remote.clientHost())
        }

        override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) =
            remote.browser.alertUnexpectedError(logger, message, e)

        override fun release() = hosting.release(this) {
            releases++
            super.release()
        }
    }

    private fun hosting(security: RemoteAppSecurity = TEST_SECURITY): RemoteHosting<HostedApp> {
        lateinit var hosting: RemoteHosting<HostedApp>
        hosting = RemoteHosting(security) { id -> HostedApp(id, hosting) }
        return hosting
    }

    @Test
    fun aSessionMade_hasTheHostInstalled_andIsReleasedOnce() {
        val made = ArrayList<HostedApp>()
        val hosting = hosting().whenMade { made += it }
        val id = TEST_SECURITY.newSessionId()

        val app = hosting.registry().getOrCreate(id, emptyMap()) as HostedApp

        assertEquals(listOf(app), made)
        assertSame(app, hosting.registry().get(id))
        app.clientPersistentStore().set("note", "kept by the client")
        assertEquals("kept by the client", app.remote.clientStorage.persistent().get("note"), "the host's storage")

        app.release()
        app.release()

        assertEquals(1, app.releases)
        assertNull(hosting.registry().get(id), "the session left the registry")
    }

    @Test
    fun aMakingThatFails_releasesWhatItMade_andTheRegistryHasNothing() {
        var made: HostedApp? = null
        val hosting = hosting().whenMade {
            made = it
            throw IllegalStateException("the first navigation failed")
        }
        val id = TEST_SECURITY.newSessionId()

        assertFailsWith<IllegalStateException> { hosting.registry().getOrCreate(id, emptyMap()) }

        assertEquals(1, made?.releases)
        assertNull(hosting.registry().get(id))
    }

    @Test
    fun anApplicationOfAnotherKey_isRefused_andReleased() {
        val other = RemoteAppSecurity(RemoteAppSecurity.newKey())
        lateinit var app: HostedApp
        // the application signs with the test's key; its registry with another
        val refusing = RemoteHosting(other) { id -> HostedApp(id, hosting()).also { app = it } }

        assertFailsWith<IllegalStateException> { refusing.registry().getOrCreate("another-key", emptyMap()) }

        assertEquals(1, app.releases)
        assertNull(refusing.registry().get("another-key"))
    }

    @Test
    fun eachApplication_isTold_andAFailureStopsNoOther() {
        val hosting = hosting()
        val first = hosting.registry().getOrCreate(TEST_SECURITY.newSessionId(), emptyMap()) as HostedApp
        val second = hosting.registry().getOrCreate(TEST_SECURITY.newSessionId(), emptyMap()) as HostedApp
        val told = ArrayList<HostedApp>()
        try {
            hosting.forEachApplication {
                told += it
                throw IllegalStateException("this one fails")
            }

            assertEquals(2, told.size)
            assertTrue(first in told && second in told)
        } finally {
            first.release()
            second.release()
        }
    }

    @Test
    fun theLimits_goToTheRegistry() {
        val limited = hosting().withLimits(3, 0).registry()
        assertEquals(3, limited.maxSessions)
        assertEquals(Duration.ZERO, limited.sessionLifeSpan)

        assertEquals(45.seconds, hosting().withLimits(0, 45).registry().sessionLifeSpan)

        val defaults = hosting().withLimits(-1, -1).registry()
        assertEquals(RemoteApplicationRegistry.UNLIMITED, defaults.maxSessions)
        assertEquals(RemoteApplicationSupport.DEFAULT_LIFE_SPAN, defaults.sessionLifeSpan)
    }

    @Test
    fun theSigningKey_isTheSameForTheSameSecretAndLabel_only() {
        val key = RemoteSigningKey.from("a-long-random-secret", "app/remote-ids/v1")

        assertEquals(32, key.size)
        assertContentEquals(key, RemoteSigningKey.from("a-long-random-secret", "app/remote-ids/v1"))
        assertFalse(key.contentEquals(RemoteSigningKey.from("another-long-random-secret", "app/remote-ids/v1")))
        assertFalse(key.contentEquals(RemoteSigningKey.from("a-long-random-secret", "app/remote-ids/v2")))
    }

    @Test
    fun withoutASecret_thereIsNoSigningKey() {
        assertFailsWith<IllegalStateException> { RemoteSigningKey.from(" ", "app/remote-ids/v1") }
        assertFailsWith<IllegalStateException> { RemoteSigningKey.from(null, "app/remote-ids/v1") }
    }
}
