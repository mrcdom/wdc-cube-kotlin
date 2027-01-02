package br.com.wdc.framework.cube.remote.conformance

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.framework.cube.remote.TEST_SECURITY
import br.com.wdc.framework.cube.remote.javalin.DispatcherController
import br.com.wdc.framework.cube.remote.javalin.DownloadController
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.javalin.Javalin
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.TestInstance

/**
 * The host fixtures of `conformance/host/` over the WebSocket route: the same messages as [HostConformanceTest], through
 * Javalin and a real socket, with the close codes the socket gets. A step after the host closed the socket goes on a
 * new one, as a client that connects again.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class HostConformanceOverWebSocketTest {

    private val registry = ConformanceApplication.hosting().registry()
    private lateinit var server: Javalin

    @BeforeAll
    fun start() {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
        server = Javalin.create { config ->
            DispatcherController.configure(config, registry)
            DownloadController.configure(config, registry)
        }.start("127.0.0.1", 0)
    }

    @AfterAll
    fun stop() {
        server.stop()
    }

    @TestFactory
    fun hostFixtures(): List<DynamicTest> {
        val dir = File(System.getProperty("conformance.dir") ?: fail("conformance.dir is not set"), "host")
        val files = dir.listFiles { f -> f.name.endsWith(".json") }?.sortedBy { it.name }.orEmpty()
        assertTrue(files.isNotEmpty(), "no host fixtures in $dir")
        return files.map { file -> DynamicTest.dynamicTest(file.name) { run(JsonParser.parseString(file.readText()).asJsonObject) } }
    }

    /** A client's socket: what the host sent it, in order, and the code it closed it with. */
    private class Listener : WebSocket.Listener {
        val messages = LinkedBlockingQueue<String>()
        val closed = CompletableFuture<Int>()
        private val text = StringBuilder()

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            text.append(data)
            if (last) {
                messages += text.toString()
                text.setLength(0)
            }
            webSocket.request(1)
            return null
        }

        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
            closed.complete(statusCode)
            return null
        }

        override fun onError(webSocket: WebSocket, error: Throwable) {
            closed.complete(-1)
        }
    }

    private fun run(fixture: JsonObject) {
        val appId = TEST_SECURITY.newSessionId()
        val route = RemoteAppSecurity.routeOf(appId)!!
        val uri = URI("ws://127.0.0.1:${server.port()}/dispatcher/$route")
        val http = HttpClient.newHttpClient()
        val matcher = FixtureMatcher()
        var listener: Listener? = null
        var socket: WebSocket? = null
        try {
            fixture["steps"].asJsonArray.forEachIndexed { index, element ->
                val step = element.asJsonObject
                if (socket == null || listener!!.closed.isDone) {
                    listener = Listener()
                    socket = http.newWebSocketBuilder().buildAsync(uri, listener!!).get(WAIT_SECONDS, TimeUnit.SECONDS)
                }
                var fetched: JsonObject? = null
                when {
                    step.has("send") ->
                        socket!!.sendText(withClientKey(matcher.substitute(step["send"]), appId).toString(), true)
                            .get(WAIT_SECONDS, TimeUnit.SECONDS)
                    step.has("sendBinary") ->
                        socket!!.sendBinary(frameOf(matcher.substitute(step["sendBinary"]).asJsonObject), true).get(WAIT_SECONDS, TimeUnit.SECONDS)
                    step.has("fetch") -> fetched = fetch(http, route, matcher.substitute(step["fetch"]).asString)
                }
                try {
                    var refused = false
                    when {
                        step.has("expect") -> {
                            val text = assertNotNull(listener!!.messages.poll(WAIT_SECONDS, TimeUnit.SECONDS), "no answer")
                            matcher.match(step["expect"], JsonParser.parseString(text))
                            refused = JsonParser.parseString(text).asJsonObject.has("error")
                        }
                        step.has("expectNothing") ->
                            assertNull(listener!!.messages.poll(QUIET_MILLIS, TimeUnit.MILLISECONDS), "an answer where none was expected")
                    }
                    if (step.has("expectPushed")) {
                        // a message the host sends on its own (a load answered): its flush, which the registry's loop
                        // runs on a host, is run here until it comes
                        val deadline = System.currentTimeMillis() + WAIT_SECONDS * 1000
                        var text: String? = null
                        while (text == null && System.currentTimeMillis() < deadline) {
                            registry.get(appId)?.remote?.flushDirtyViews()
                            text = listener!!.messages.poll(10, TimeUnit.MILLISECONDS)
                        }
                        assertNotNull(text, "no message pushed")
                        matcher.match(step["expectPushed"], JsonParser.parseString(text))
                    }
                    if (step.has("expectFetched")) matcher.match(step["expectFetched"], fetched!!)
                    if (step.has("expectClosed")) {
                        assertEquals(step["expectClosed"].asInt, listener!!.closed.get(WAIT_SECONDS, TimeUnit.SECONDS), "the close code")
                    } else if (refused) {
                        // a refusal closes the socket: the next step connects again
                        listener!!.closed.get(WAIT_SECONDS, TimeUnit.SECONDS)
                    }
                } catch (e: AssertionError) {
                    throw AssertionError("step ${index + 1}: ${e.message}", e)
                }
            }
        } finally {
            if (listener?.closed?.isDone == false) socket?.sendClose(WebSocket.NORMAL_CLOSURE, "")
            registry.get(appId)?.release()
        }
    }

    /** Fetches a download's address over HTTP, relative to the session's dispatcher address. */
    private fun fetch(http: HttpClient, route: String, url: String): JsonObject {
        val address = URI("http://127.0.0.1:${server.port()}/dispatcher/$route/$url")
        val request = HttpRequest.newBuilder(address).GET().build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofByteArray())
        return JsonObject().apply {
            addProperty("status", response.statusCode())
            if (response.statusCode() == 200) {
                // what a download is answered with: never sniffed, never cached, sandboxed, and named
                val headers = response.headers()
                assertEquals("nosniff", headers.firstValue("X-Content-Type-Options").orElse(null))
                assertEquals("sandbox; default-src 'none'", headers.firstValue("Content-Security-Policy").orElse(null))
                assertTrue(headers.firstValue("Cache-Control").orElse("").contains("no-store"))
                assertTrue(headers.firstValue("Content-Disposition").orElse("").startsWith("attachment;"))
                addProperty("type", headers.firstValue("Content-Type").orElse("").substringBefore(';'))
                addProperty("base64", Base64.getEncoder().encodeToString(response.body()))
            }
        }
    }

    /**
     * `"$clientKey"`: a new P-256 public key, as a client makes one for its handshake; `"$appId"`: the session id the
     * socket proves its session with.
     */
    private fun withClientKey(message: JsonElement, appId: String): JsonElement {
        val obj = message.asJsonObject
        if (obj["appId"]?.takeIf { it.isJsonPrimitive }?.asString == "\$appId") obj.addProperty("appId", appId)
        if (obj["clientKey"]?.asString == "\$clientKey") {
            val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            obj.addProperty("clientKey", Base64.getEncoder().encodeToString(pair.public.encoded))
        }
        return obj
    }

    private companion object {
        const val WAIT_SECONDS = 5L
        const val QUIET_MILLIS = 300L
    }
}
