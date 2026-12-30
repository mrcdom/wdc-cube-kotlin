package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import com.google.gson.Gson
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The dispatcher's handshake of a session that already started: answered at once, also while an action runs. */
class DispatcherHandshakeTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    private val registry = RemoteHosting(TEST_SECURITY, ::TestRemoteApplication).registry()
    private val dispatcher = RemoteDispatcher(registry)
    private val appId = TEST_SECURITY.newSessionId()
    private val route = RemoteAppSecurity.routeOf(appId)!!
    private val release = CountDownLatch(1)

    @AfterTest
    fun stop() {
        release.countDown()
        registry.get(appId)?.release()
    }

    private fun hello(connection: TestConnection, requestId: Double) = dispatcher.received(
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
