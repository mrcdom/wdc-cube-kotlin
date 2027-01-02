package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import com.google.gson.Gson
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The dispatcher's handshake of a session that already started: answered at once, also while an action runs. */
class DispatcherHandshakeTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    private val registry = RemoteHosting(TEST_SECURITY) { _, id -> TestRemoteApplication(id) }.registry()
    private val dispatcher = RemoteDispatcher(registry)
    private val appId = TEST_SECURITY.newSessionId()
    private val route = RemoteAppSecurity.routeOf(appId)!!
    private val release = CountDownLatch(1)

    @AfterTest
    fun stop() {
        release.countDown()
        registry.get(appId)?.release()
    }

    private fun hello(connection: WebSocketConnection, requestId: Double) = dispatcher.received(
        route,
        connection,
        Gson().toJson(
            mapOf(
                "requestId" to requestId, "protocol" to RemoteProtocol.VERSION, "appId" to appId,
                "clientKey" to newClientKey(),
            ),
        ),
    )

    @Test
    fun aReconnectionDuringAnActionOutsideAMessage_isAnsweredAtOnce_andHoldsBackNoTakeover() {
        val first = TestConnection()
        dispatcher.connected(route, first)
        hello(first, 0.0)
        // the message after the handshake makes the session
        dispatcher.received(
            route, first, Gson().toJson(mapOf("requestId" to 1.0, "storage" to emptyMap<String, Any>())),
        )
        val app = registry.get(appId) as TestRemoteApplication

        // an action no message started (a load's answer, say), still running
        val holding = CountDownLatch(1)
        val action = thread(isDaemon = true) {
            kotlinx.coroutines.runBlocking {
                app.runAction {
                    holding.countDown()
                    release.await()
                }
            }
        }
        assertTrue(holding.await(5, TimeUnit.SECONDS))

        // a reconnection: its handshake is answered while the action runs
        val second = TestConnection()
        dispatcher.connected(route, second)
        val handshake = thread(isDaemon = true) { hello(second, 1.0) }
        handshake.join(5_000)
        assertFalse(handshake.isAlive, "the handshake ended while the action runs")
        assertTrue(second.sent.any { "serverKey" in it }, "its answer went")

        // another connection of the session takes it over, and a close comes: neither waits for that answer
        val third = TestConnection()
        val takeover = thread(isDaemon = true) {
            dispatcher.connected(route, third)
            hello(third, 1.0)
            dispatcher.closed(route, second)
        }
        takeover.join(2_000)
        assertFalse(takeover.isAlive, "the takeover and the close did not wait for the action")

        release.countDown()
        action.join(5_000)
    }

    /**
     * A page reconnects while the session writes to its old connection: the takeover closes the old socket, the write
     * fails on it, and the transport tells the close on the writing thread, which holds the session's locks. The new
     * connection's handshake waits for those locks holding none of its own, so the close goes, the write ends and the
     * handshake is answered.
     */
    @Test
    fun aWriteThatFailsOnTheReplacedConnection_letsTheNewHandshakeThrough() {
        val armed = AtomicBoolean()
        val writing = CountDownLatch(1)
        val old = object : WebSocketConnection {
            override fun sendText(text: String) {
                if (!armed.compareAndSet(true, false)) return
                writing.countDown()
                release.await(10, TimeUnit.SECONDS)
                // as the transport does: the send fails on the closed socket, and its close is told on this thread
                dispatcher.closed(route, this)
                throw IOException("The WebSocket is closed")
            }

            override fun close(code: Int, reason: String) {}
        }
        dispatcher.connected(route, old)
        hello(old, 0.0)
        dispatcher.received(route, old, Gson().toJson(mapOf("requestId" to 1.0, "storage" to emptyMap<String, Any>())))
        assertTrue(registry.get(appId) != null, "the session was made")

        // an event of a view the session no longer has: its answer sends every view again, to the old connection
        armed.set(true)
        val answering = thread(isDaemon = true) {
            dispatcher.received(route, old, Gson().toJson(mapOf("requestId" to 2.0, "event" to listOf("gone:9:1"))))
        }
        assertTrue(writing.await(5, TimeUnit.SECONDS), "the old connection is being written")

        val current = TestConnection()
        val reconnecting = thread(isDaemon = true) {
            dispatcher.connected(route, current)
            hello(current, 2.0)
        }
        reconnecting.join(300)
        release.countDown()

        reconnecting.join(5_000)
        answering.join(5_000)
        assertFalse(reconnecting.isAlive, "the new handshake is not stuck")
        assertFalse(answering.isAlive, "nor the write that failed")
        assertTrue(current.sent.any { "serverKey" in it }, "the new connection got the handshake's answer")
    }

    /**
     * A page is reloaded while its session is still being made: the new connection takes over before the registry
     * holds the session. The connection replaced gets nothing more, and the new one gets the screen and what the
     * session wrote to the client's storage while it was made, after its handshake's answer.
     */
    @Test
    fun aSessionMadeWhileItsConnectionIsReplaced_goesToTheNewConnection() {
        val making = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val slow = RemoteHosting(TEST_SECURITY) { _, id ->
            TestRemoteApplication(id).also {
                it.remote.clientStorage.persistent().set("note", "written while the session is made")
                making.countDown()
                finish.await(10, TimeUnit.SECONDS)
            }
        }.registry()
        val dispatcher = RemoteDispatcher(slow)
        fun hello(connection: WebSocketConnection) = dispatcher.received(
            route, connection,
            Gson().toJson(
                mapOf(
                    "requestId" to 0.0, "protocol" to RemoteProtocol.VERSION, "appId" to appId,
                    "clientKey" to newClientKey(),
                ),
            ),
        )
        fun bootstrap(connection: WebSocketConnection) = dispatcher.received(
            route, connection, Gson().toJson(mapOf("requestId" to 0.0, "storage" to emptyMap<String, Any>())),
        )
        val first = TestConnection()
        val second = TestConnection()
        try {
            dispatcher.connected(route, first)
            hello(first)
            val made = thread(isDaemon = true) { bootstrap(first) }
            assertTrue(making.await(5, TimeUnit.SECONDS), "the session is being made")
            val sentBefore = first.sent.size

            dispatcher.connected(route, second)
            hello(second)
            assertTrue(4004 in first.closes, "its handshake took over")
            assertTrue(second.sent.single().contains("serverKey"), "the handshake's answer goes first")
            finish.countDown()
            made.join(5_000)
            assertFalse(made.isAlive, "the session was made")
            bootstrap(second)

            assertEquals(sentBefore, first.sent.size, "nothing more goes to the connection replaced")
            assertTrue(second.sent.any { "scopes" in it }, "the screen goes to the new connection")
            assertTrue(second.sent.any { "storage" in it }, "and the storage's changes too")
        } finally {
            finish.countDown()
            slow.get(appId)?.release()
        }
    }

    @Test
    fun aMessageThatIsNotCarriedOut_countsAsFailed_andOneThatIs_doesNot() {
        val outcomes = CopyOnWriteArrayList<Boolean>()
        val listening = registry.onMessage { _, failed -> outcomes += failed }
        try {
            val connection = TestConnection()
            dispatcher.connected(route, connection)
            // before the handshake: refused
            dispatcher.received(route, connection, Gson().toJson(mapOf("requestId" to 1.0)))
            // unreadable
            dispatcher.received(route, connection, "not json")
            // a protocol the host does not speak: refused
            dispatcher.received(
            route, connection,
            Gson().toJson(mapOf("requestId" to 0.0, "protocol" to 999.0, "clientKey" to newClientKey())),
        )
            // carried out
            hello(connection, 0.0)

            kotlin.test.assertEquals(listOf(true, true, true, false), outcomes.toList())
        } finally {
            listening.remove()
        }
    }

    @Test
    fun theAnswerToANewSessionsHandshake_startsANewPagesCountAgain_andEchoesAnotherPagesId() {
        val connection = TestConnection()
        dispatcher.connected(route, connection)
        dispatcher.received(
            route,
            connection,
            Gson().toJson(
                mapOf(
                    "requestId" to 7.0, "newPage" to true, "protocol" to RemoteProtocol.VERSION, "appId" to appId,
                    "clientKey" to newClientKey(),
                ),
            ),
        )
        val other = TestConnection()
        dispatcher.connected(route, other)
        hello(other, 7.0)

        fun idOf(text: String) = (Gson().fromJson(text, Map::class.java)["requestId"] as Number).toLong()
        kotlin.test.assertEquals(RemoteProtocol.NEW_PAGE, idOf(connection.sent.last()))
        kotlin.test.assertEquals(7L, idOf(other.sent.last()))
    }
}
