package br.com.wdc.framework.cube.remote.conformance

import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.function.Registration
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.commons.util.Defer
import br.com.wdc.framework.cube.remote.CapacityExceededException
import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.framework.cube.remote.RemoteDispatcher
import br.com.wdc.framework.cube.remote.RemoteProtocol
import br.com.wdc.framework.cube.remote.TEST_SECURITY
import br.com.wdc.framework.cube.remote.TestConnection
import br.com.wdc.framework.cube.remote.WebSocketConnection
import br.com.wdc.framework.cube.remote.newClientKey
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

/**
 * What one socket, or one client, may hold: a socket that sends no handshake in time is closed and holds nothing, and
 * a client address holds at most its share of the sessions.
 */
class SocketLimitsTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    /** A socket whose client is at [clientIp]. */
    private class ConnectionAt(override val clientIp: String, private val held: TestConnection = TestConnection()) :
        WebSocketConnection by held {
        val closes get() = held.closes
    }

    /** Keeps what it is asked to run later, for the test to run it. */
    private class HeldWork : ScheduledExecutor {
        val later = CopyOnWriteArrayList<() -> Unit>()

        override fun execute(command: () -> Unit): Registration = Registration.noop()

        override fun schedule(command: () -> Unit, delay: Duration): Registration {
            later += command
            return Registration { later -= command }
        }

        override fun scheduleAtFixedRate(command: () -> Unit, initialDelay: Duration, period: Duration) =
            Registration.noop()

        override fun scheduleWithFixedDelay(command: () -> Unit, initialDelay: Duration, delay: Duration) =
            Registration.noop()

        fun runAll() = later.toList().forEach { it() }
    }

    private fun handshake(appId: String) =
        """{"requestId": -1, "clientKey": "${newClientKey()}", "appId": "$appId", "protocol": 3}"""

    private val first = """{"requestId": 0, "event": ["7b32e816a191:0:2"], "storage": {}}"""

    private fun routeOf(appId: String) = RemoteAppSecurity.routeOf(appId)!!

    @Test
    fun aSocketWithoutItsHandshakeInTime_isClosed_andOneWithIt_staysOpen() {
        val registry = ConformanceApplication.hosting().registry()
        val work = HeldWork()
        val cleanUp = Defer()
        registry.init(work, cleanUp)
        try {
            val dispatcher = RemoteDispatcher(registry)
            val silent = TestConnection()
            val appId = TEST_SECURITY.newSessionId()
            dispatcher.connected(routeOf(appId), silent)

            val talking = TestConnection()
            val otherId = TEST_SECURITY.newSessionId()
            dispatcher.connected(routeOf(otherId), talking)
            dispatcher.received(routeOf(otherId), talking, handshake(otherId))
            assertEquals(1, work.later.size, "its handshake took the close away")

            work.runAll()

            assertEquals(listOf(RemoteProtocol.CLOSE_POLICY_VIOLATION), silent.closes.toList())
            assertEquals(listOf(), talking.closes.toList())
            // the closed socket holds nothing: a late handshake on it is not read
            dispatcher.received(routeOf(appId), silent, handshake(appId))
            assertEquals(listOf(), silent.sent.toList())
        } finally {
            cleanUp.run()
        }
    }

    @Test
    fun anAddressPastItsShare_isRefused_andAnotherGoesOn() {
        val registry = ConformanceApplication.hosting().registry()
        registry.sessionsPerAddress = 1
        val dispatcher = RemoteDispatcher(registry)
        val made = ArrayList<String>()
        try {
            val firstId = TEST_SECURITY.newSessionId()
            val a = ConnectionAt("10.0.0.1")
            dispatcher.connected(routeOf(firstId), a)
            dispatcher.received(routeOf(firstId), a, handshake(firstId))
            dispatcher.received(routeOf(firstId), a, first)
            assertNotNull(registry.get(firstId))
            made += firstId

            val secondId = TEST_SECURITY.newSessionId()
            val b = ConnectionAt("10.0.0.1")
            dispatcher.connected(routeOf(secondId), b)
            dispatcher.received(routeOf(secondId), b, handshake(secondId))
            dispatcher.received(routeOf(secondId), b, first)
            assertNull(registry.get(secondId), "its address holds its share")
            assertEquals(listOf(RemoteProtocol.CLOSE_CAPACITY_EXCEEDED), b.closes.toList())

            val thirdId = TEST_SECURITY.newSessionId()
            val c = ConnectionAt("10.0.0.2")
            dispatcher.connected(routeOf(thirdId), c)
            dispatcher.received(routeOf(thirdId), c, handshake(thirdId))
            dispatcher.received(routeOf(thirdId), c, first)
            assertNotNull(registry.get(thirdId), "another address takes its own")
            made += thirdId
        } finally {
            for (id in made) registry.get(id)?.release()
        }
    }

    @Test
    fun sessionsMadeAtOnceForOneAddress_passItsShareNever_evenBeforeAnyConnectionIsAttached() {
        val registry = ConformanceApplication.hosting().registry()
        val share = 3
        val tries = 24
        registry.sessionsPerAddress = share
        val ids = List(tries) { TEST_SECURITY.newSessionId() }
        val made = AtomicInteger()
        val refused = CopyOnWriteArrayList<CapacityExceededException>()
        val go = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(tries)
        try {
            for (id in ids) {
                pool.execute {
                    go.await()
                    try {
                        registry.getOrCreate(id, emptyMap(), "10.0.0.9")
                        made.incrementAndGet()
                    } catch (e: CapacityExceededException) {
                        refused += e
                    }
                }
            }
            go.countDown()
            pool.shutdown()
            assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS))

            assertEquals(share, made.get(), "no more than its share, though none of them was ever attached")
            assertEquals(tries - share, refused.size)
            assertEquals("Address 10.0.0.9 has reached its $share live sessions", refused.first().message)
            assertEquals("10.0.0.9", refused.first().address)
            assertNotNull(registry.getOrCreate(TEST_SECURITY.newSessionId(), emptyMap(), "10.0.0.10").also {
                it.release()
            }, "another address takes its own")
        } finally {
            pool.shutdownNow()
            for (id in ids) registry.get(id)?.release()
        }
    }

    @Test
    fun aHandshakeOfAnotherRoute_orForged_isClosed_andTakesNothing() {
        val registry = ConformanceApplication.hosting().registry()
        val dispatcher = RemoteDispatcher(registry)
        val appId = TEST_SECURITY.newSessionId()
        val other = TEST_SECURITY.newSessionId()

        val wrongRoute = TestConnection()
        dispatcher.connected(routeOf(appId), wrongRoute)
        dispatcher.received(routeOf(appId), wrongRoute, handshake(other))
        assertEquals(listOf(RemoteProtocol.CLOSE_SESSION_INVALID), wrongRoute.closes.toList())
        assertEquals(listOf(), wrongRoute.sent.toList())

        val forged = TestConnection()
        dispatcher.connected(routeOf(appId), forged)
        dispatcher.received(routeOf(appId), forged, handshake(routeOf(appId) + ".forged"))
        assertEquals(listOf(RemoteProtocol.CLOSE_SESSION_INVALID), forged.closes.toList())

        val noRoute = TestConnection()
        dispatcher.connected("not/a route", noRoute)
        assertEquals(listOf(RemoteProtocol.CLOSE_SESSION_INVALID), noRoute.closes.toList())
        assertNull(registry.get(appId))
    }
}
