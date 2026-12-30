package br.com.wdc.framework.rest

import br.com.wdc.framework.api.sample.ORDER_CONTRACTS
import br.com.wdc.framework.api.server.ApiDispatcher
import br.com.wdc.framework.rest.action.Shop
import br.com.wdc.framework.rest.testing.RestTestServer
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.Socket
import java.net.SocketTimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Nothing under the API's base, nor beside it, answers before the whole request body arrived.
 *
 * A route that answers without reading the body — one that does not need it, a refusal of the method, of the
 * credential, a path with no action — would leave the rest of the body on its way: the server then closes the connection with data
 * unread, which resets it, and the client may lose the very answer it was sent, or send its next request on a
 * connection that is closing ("header parser received no bytes"). The body goes here over a raw socket, in two parts:
 * no answer may come before the second, the right one must come after it, and the next request is served on the same
 * connection.
 */
class UnreadRequestBodyTest {

    private fun server() = RestTestServer { config ->
        JavalinApiRoutes.configure(config, ApiDispatcher(Shop().invoker, ORDER_CONTRACTS))
        JavalinApiRoutes.beside(config, "/ignores-the-body")
        config.routes.post("/ignores-the-body") { ctx -> ctx.result("ok") }
        config.routes.get("/ping") { ctx -> ctx.result("pong") }
    }

    @Test
    fun aRouteBesideTheApiThatDoesNotReadTheBody_answersAfterItArrived() = check("/ignores-the-body", 200, "ok")

    @Test
    fun aMethodThePathDoesNotTake_isAnsweredAfterTheBodyArrived() = check("/api/orders/x", 405, null)

    @Test
    fun aMissingCredential_isAnsweredAfterTheBodyArrived() = check("/api/orders", 401, null)

    @Test
    fun aRefusedCredential_isAnsweredAfterTheBodyArrived() = check("/api/orders", 401, null, token = "nobody")

    @Test
    fun aPathWithNoAction_isAnsweredAfterTheBodyArrived() = check("/api/missing", 404, null)

    @Test
    fun anActionThatReadsTheBody_getsAllOfIt() = check("/api/orders", 400, null, token = "user-jane")

    private fun check(path: String, status: Int, body: String?, token: String? = null) {
        server().use { server ->
            Socket("127.0.0.1", server.port).use { socket ->
                socket.soTimeout = 300
                val out = socket.getOutputStream()
                val input = socket.getInputStream()
                val length = (FIRST + SECOND).toByteArray().size
                out.write(
                    (
                        "POST $path HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/json\r\n" +
                            (token?.let { "Authorization: Bearer $it\r\n" } ?: "") +
                            "Content-Length: $length\r\n\r\n$FIRST"
                        ).toByteArray()
                )
                out.flush()

                // the first part alone: no answer yet
                assertNull(readAnswer(input), "an answer came before the whole body")

                out.write(SECOND.toByteArray())
                out.flush()
                socket.soTimeout = 5_000
                val answer = readAnswer(input) ?: error("no answer after the whole body")
                assertEquals(status, answer.status, answer.toString())
                if (body != null) assertEquals(body, answer.body)

                // the connection is still good for the next request
                out.write("GET /ping HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray())
                out.flush()
                val next = readAnswer(input) ?: error("no answer to the next request on the same connection")
                assertEquals(200, next.status, next.toString())
                assertEquals("pong", next.body)
            }
        }
    }

    private data class Answer(val status: Int, val headers: Map<String, String>, val body: String)

    /** One HTTP/1.1 answer, or `null` if none starts before the socket's timeout. */
    private fun readAnswer(input: InputStream): Answer? {
        val head = ByteArrayOutputStream()
        try {
            while (!head.toString(Charsets.ISO_8859_1).endsWith("\r\n\r\n")) {
                val b = input.read()
                if (b < 0) error("the server closed the connection: '$head'")
                head.write(b)
            }
        } catch (e: SocketTimeoutException) {
            if (head.size() == 0) return null
            throw e
        }
        val lines = head.toString(Charsets.ISO_8859_1).trimEnd().split("\r\n")
        val status = lines.first().split(" ")[1].toInt()
        val headers = lines.drop(1).associate { line -> line.substringBefore(':').lowercase() to line.substringAfter(':').trim() }
        val body = when {
            headers["content-length"] != null -> String(input.readNBytes(headers.getValue("content-length").toInt()))
            headers["transfer-encoding"].equals("chunked", ignoreCase = true) -> readChunked(input)
            else -> ""
        }
        assertTrue(headers["connection"]?.equals("close", ignoreCase = true) != true, "the server is closing the connection")
        return Answer(status, headers, body)
    }

    private fun readChunked(input: InputStream): String {
        val body = ByteArrayOutputStream()
        while (true) {
            val size = readLine(input).substringBefore(';').trim().toInt(16)
            if (size == 0) {
                readLine(input)
                return body.toString(Charsets.UTF_8)
            }
            body.write(input.readNBytes(size))
            readLine(input)
        }
    }

    private fun readLine(input: InputStream): String {
        val line = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0 || b == '\n'.code) return line.toString(Charsets.ISO_8859_1).trimEnd('\r')
            line.write(b)
        }
    }

    private companion object {
        const val FIRST = "{\"first\": \"part of the body\", "
        const val SECOND = "\"second\": \"the rest of it\"}"
    }
}
