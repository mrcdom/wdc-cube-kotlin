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

/** The dispatcher's handshake of a session that already started: its answer waits for the turn of the actions. */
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
    fun aHandshakeWaitingForAnAction_holdsBackNoOtherConnectionOfItsSession() {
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

        // a reconnection: its handshake's answer waits for the action
        val second = Connection()
        dispatcher.connected(appId, second)
        val handshake = thread(isDaemon = true) { hello(second, 1.0) }
        handshake.join(300)
        assertTrue(handshake.isAlive && second.sent.isEmpty(), "the answer waits for the action")

        // another connection of the session takes it over, and a close comes: neither waits for that answer
        val third = Connection()
        val takeover = thread(isDaemon = true) {
            dispatcher.connected(appId, third)
            dispatcher.closed(appId, second)
        }
        takeover.join(2_000)
        assertFalse(takeover.isAlive, "the takeover and the close did not wait for the action")

        release.countDown()
        handshake.join(5_000)
        action.join(5_000)
        assertFalse(handshake.isAlive, "the handshake ended once the action did")
    }
}
