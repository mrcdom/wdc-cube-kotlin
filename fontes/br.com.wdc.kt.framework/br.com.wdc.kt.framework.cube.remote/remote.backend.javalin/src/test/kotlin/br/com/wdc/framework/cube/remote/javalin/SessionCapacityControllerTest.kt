package br.com.wdc.framework.cube.remote.javalin

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.framework.cube.remote.RemoteApplication
import br.com.wdc.framework.cube.remote.RemoteApplicationSupport
import br.com.wdc.framework.cube.remote.RemoteHosting
import br.com.wdc.framework.cube.remote.RemoteProtocol
import io.javalin.Javalin
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.concurrent.CompletionStage
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A host with its most sessions alive hands out no id (`503 {"error":"capacity_exceeded"}`) and closes a socket that
 * would make one with 4003; once a place is free, it does both again.
 */
class SessionCapacityControllerTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    /** A session that does not outlive its connection: closing its socket frees its place. */
    private class PageApplication(id: String) : CubeApplication(listOf(TEST_ROOT)), RemoteApplication {
        class PageScope : Scope() {
            companion object {
                const val CLASS_ID = "0123456789ab"
            }
        }

        override val remote = RemoteApplicationSupport(id, this, content = PageScope(), security = TEST_SECURITY)

        override fun keepsSessionWithoutConnection() = false

        override fun updateHistory() = remote.updateHistory()

        override fun release() {
            remote.release()
            super.release()
        }
    }

    private val registry = RemoteHosting(TEST_SECURITY, ::PageApplication).withLimits(1, -1).registry()

    private val server: Javalin = Javalin.create { config ->
        DispatcherController.configure(config, registry)
        SessionInitController.configure(config, registry)
    }.start("127.0.0.1", 0)

    private val http = HttpClient.newHttpClient()

    @AfterTest
    fun stop() {
        registry.applications().forEach { it.release() }
        server.stop()
    }

    private fun askForAnId(): HttpResponse<String> = http.send(
        HttpRequest.newBuilder(URI("http://127.0.0.1:${server.port()}${SessionInitController.PATH}")).build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    /** A client's socket: what the host sent it, and the code it closed it with. */
    private inner class Client(private val id: String) : WebSocket.Listener {
        val received = LinkedBlockingQueue<String>()
        val closed = LinkedBlockingQueue<Int>()
        private val text = StringBuilder()
        val socket: WebSocket = http.newWebSocketBuilder()
            .buildAsync(URI("ws://127.0.0.1:${server.port()}/dispatcher/${RemoteAppSecurity.routeOf(id)}"), this)
            .get(5, TimeUnit.SECONDS)

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            text.append(data)
            if (last) {
                received += text.toString()
                text.setLength(0)
            }
            webSocket.request(1)
            return null
        }

        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
            closed += statusCode
            return null
        }

        fun hello() {
            val key = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            val clientKey = Base64.getEncoder().encodeToString(key.public.encoded)
            val hello = """{"requestId":-1,"clientKey":"$clientKey","appId":"$id","protocol":3,"newPage":true}"""
            socket.sendText(hello, true)
                .get(5, TimeUnit.SECONDS)
        }

        /** The first message after the handshake: the one that makes the session. */
        fun first() {
            socket.sendText("""{"requestId":0,"storage":{}}""", true).get(5, TimeUnit.SECONDS)
        }
    }

    @Test
    fun aHostWithItsMostSessions_handsOutNoId_andClosesTheSocketOfAnother_untilAPlaceIsFree() {
        val first = Client(TEST_SECURITY.newSessionId())
        first.hello()
        assertTrue("serverKey" in assertNotNull(first.received.poll(5, TimeUnit.SECONDS)))
        first.first()
        assertNotNull(first.received.poll(5, TimeUnit.SECONDS))
        assertTrue(registry.isFull)

        val refused = askForAnId()
        assertEquals(503, refused.statusCode())
        assertEquals("""{"error":"capacity_exceeded"}""", refused.body())

        // a page that kept an id from before, past the request for one
        val secondId = TEST_SECURITY.newSessionId()
        val second = Client(secondId)
        second.hello()
        assertTrue("serverKey" in assertNotNull(second.received.poll(5, TimeUnit.SECONDS)), "its handshake is answered")
        second.first()
        assertEquals(RemoteProtocol.CLOSE_CAPACITY_EXCEEDED, second.closed.poll(5, TimeUnit.SECONDS))
        assertNull(second.received.poll(100, TimeUnit.MILLISECONDS), "no answer to the message that would make it")
        assertNull(registry.get(secondId), "no session made")

        // the first page goes away: its place is kept a moment for it, then freed
        val firstSession = registry.applications().single()
        first.socket.sendClose(WebSocket.NORMAL_CLOSURE, "").get(5, TimeUnit.SECONDS)
        val pastTheGrace = { System.currentTimeMillis() + RemoteApplicationSupport.GRACE_AFTER_DROP.inWholeMilliseconds + 1_000 }
        val deadline = System.currentTimeMillis() + 5_000
        while (!firstSession.remote.isExpired(pastTheGrace()) && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertTrue(registry.isFull, "the place is kept while the page may come back")
        registry.removeExpireds(pastTheGrace())
        assertEquals(200, askForAnId().statusCode())
        val again = Client(secondId)
        again.hello()
        assertTrue("serverKey" in assertNotNull(again.received.poll(5, TimeUnit.SECONDS)))
    }
}
