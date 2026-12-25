package br.com.wdc.framework.cube.remote.conformance

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.remote.RemoteApplicationRegistry
import br.com.wdc.framework.cube.remote.TEST_SECURITY
import br.com.wdc.framework.cube.remote.javalin.DispatcherController
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import io.javalin.Javalin
import java.io.File
import java.net.URI
import java.net.http.HttpClient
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

    private val registry = RemoteApplicationRegistry(TEST_SECURITY, ::ConformanceApplication)
    private lateinit var server: Javalin

    @BeforeAll
    fun start() {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
        server = Javalin.create { config -> DispatcherController.configure(config, registry) }.start("127.0.0.1", 0)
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

    private fun run(fixture: com.google.gson.JsonObject) {
        val appId = TEST_SECURITY.newSessionId()
        val uri = URI("ws://127.0.0.1:${server.port()}/dispatcher/$appId")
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
                socket!!.sendText(withClientKey(matcher.substitute(step["send"])).toString(), true).get(WAIT_SECONDS, TimeUnit.SECONDS)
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

    /** `"$clientKey"`: a new P-256 public key, as a client makes one for its handshake. */
    private fun withClientKey(message: JsonElement): JsonElement {
        val obj = message.asJsonObject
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
