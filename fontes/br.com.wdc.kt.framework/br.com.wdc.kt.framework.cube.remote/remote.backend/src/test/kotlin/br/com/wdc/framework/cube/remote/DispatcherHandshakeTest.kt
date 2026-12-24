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

    private val registry = RemoteApplicationRegistry(TEST_SECURITY, ::TestRemoteApplication)
    private val dispatcher = RemoteDispatcher(registry)
    private val appId = TEST_SECURITY.newSessionId()
    private val release = CountDownLatch(1)

    @AfterTest
    fun stop() {
        release.countDown()
        registry.get(appId)?.release()
    }

    private class Connection : WebSocketConnection {
        val sent = CopyOnWriteArrayList<String>()

        override fun sendText(text: String) {
            sent += text
        }

        override fun close(code: Int, reason: String) {}
    }

    private fun hello(connection: Connection, requestId: Double) = dispatcher.received(
        appId,
        connection,
        Gson().toJson(mapOf("requestId" to requestId, "protocol" to RemoteProtocol.VERSION, "clientKey" to newClientKey())),
    )

    private fun newClientKey(): String {
        val pair = java.security.KeyPairGenerator.getInstance("EC")
            .apply { initialize(java.security.spec.ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        return java.util.Base64.getEncoder().encodeToString(pair.public.encoded)
    }

    @Test
    fun aReconnectionDuringAnActionOutsideAMessage_isAnsweredAtOnce_andHoldsBackNoTakeover() {
        val first = Connection()
        dispatcher.connected(appId, first)
        hello(first, 0.0)
        // the message after the handshake makes the session
        dispatcher.received(appId, first, Gson().toJson(mapOf("requestId" to 1.0, "storage" to emptyMap<String, Any>())))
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
        val second = Connection()
        dispatcher.connected(appId, second)
        val handshake = thread(isDaemon = true) { hello(second, 1.0) }
        handshake.join(5_000)
        assertFalse(handshake.isAlive, "the handshake ended while the action runs")
        assertTrue(second.sent.any { "serverKey" in it }, "its answer went")

        // another connection of the session takes it over, and a close comes: neither waits for that answer
        val third = Connection()
        val takeover = thread(isDaemon = true) {
            dispatcher.connected(appId, third)
            dispatcher.closed(appId, second)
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
            val connection = Connection()
            dispatcher.connected(appId, connection)
            // before the handshake: refused
            dispatcher.received(appId, connection, Gson().toJson(mapOf("requestId" to 1.0)))
            // unreadable
            dispatcher.received(appId, connection, "not json")
            // a protocol the host does not speak: refused
            dispatcher.received(appId, connection, Gson().toJson(mapOf("requestId" to 0.0, "protocol" to 999.0, "clientKey" to newClientKey())))
            // carried out
            hello(connection, 0.0)

            kotlin.test.assertEquals(listOf(true, true, true, false), outcomes.toList())
        } finally {
            listening.remove()
        }
    }

    @Test
    fun theAnswerToANewSessionsHandshake_startsANewPagesCountAgain_andEchoesAnotherPagesId() {
        val connection = Connection()
        dispatcher.connected(appId, connection)
        dispatcher.received(
            appId,
            connection,
            Gson().toJson(mapOf("requestId" to 7.0, "newPage" to true, "protocol" to RemoteProtocol.VERSION, "clientKey" to newClientKey())),
        )
        val other = Connection()
        dispatcher.connected(appId, other)
        hello(other, 7.0)

        fun idOf(text: String) = (Gson().fromJson(text, Map::class.java)["requestId"] as Number).toLong()
        kotlin.test.assertEquals(RemoteProtocol.NEW_PAGE, idOf(connection.sent.last()))
        kotlin.test.assertEquals(7L, idOf(other.sent.last()))
    }
}
