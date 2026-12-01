package br.com.wdc.store.test.fault

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.Collections

/**
 * An HTTP/1.1 proxy between a client and the server under test that does what a network, a reverse proxy and an HTTP
 * client do: loses a request before it arrives, or a response after the server carried the request out, sends a
 * request twice, or answers in the server's place. What happens to each request comes from a [plan], one fault per
 * request in the order they arrive, then [Fault.PASS].
 *
 * Each request goes to the server on a connection of its own, marked `Connection: close`, so the response ends where
 * the server closes it.
 */
internal class FaultProxy(private val upstreamPort: Int) : AutoCloseable {

    enum class Fault {
        /** The request goes and its response comes back. */
        PASS,

        /** The request never reaches the server: the connection drops. */
        DROP_REQUEST,

        /** The server carries the request out, and the connection drops before its response gets back. */
        DROP_RESPONSE,

        /** The request reaches the server twice, as when a client sends it again by itself; the second answer comes back. */
        DUPLICATE,

        /** The server carries the request out, and the client gets a 502 in place of its answer, as from a reverse proxy. */
        BAD_GATEWAY,
    }

    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())

    /** Whether the client's connection stays open between requests, as a pooled connection does. */
    @Volatile
    var keepAlive = false

    private val plan = ArrayDeque<Fault>()
    private val log = Collections.synchronizedList(ArrayList<String>())

    init {
        Thread.ofVirtual().start(::acceptLoop)
    }

    val baseUrl: String get() = "http://127.0.0.1:${server.localPort}"

    /** The faults of the next requests, in order; the requests after them pass. */
    @Synchronized
    fun plan(faults: List<Fault>) {
        plan.clear()
        plan.addAll(faults)
        log.clear()
    }

    /** Each request seen since the plan, with its fault ("POST /api/tx/begin DROP_RESPONSE"). */
    fun log(): List<String> = synchronized(log) { log.toList() }

    @Synchronized
    private fun next(): Fault = plan.removeFirstOrNull() ?: Fault.PASS

    override fun close() = server.close()

    private fun acceptLoop() {
        while (!server.isClosed) {
            val client = try {
                server.accept()
            } catch (_: IOException) {
                return
            }
            Thread.ofVirtual().start { serve(client) }
        }
    }

    private fun serve(client: Socket) {
        try {
            client.use {
                val input = client.getInputStream()
                while (true) {
                    val request = readRequest(input) ?: return
                    val fault = next()
                    log += "${request.line} $fault"
                    if (fault == Fault.DROP_REQUEST) return
                    var response = forward(request)
                    if (fault == Fault.DUPLICATE) response = forward(request)
                    if (fault == Fault.DROP_RESPONSE) return
                    if (fault == Fault.BAD_GATEWAY) {
                        response = "HTTP/1.1 502 Bad Gateway\r\nContent-Type: text/html\r\nConnection: close\r\n\r\n<html>502</html>"
                            .toByteArray(StandardCharsets.ISO_8859_1)
                    }
                    if (!keepAlive) {
                        client.getOutputStream().write(response)
                        client.getOutputStream().flush()
                        return // the response said Connection: close
                    }
                    client.getOutputStream().write(keptAlive(response))
                    client.getOutputStream().flush()
                }
            }
        } catch (_: IOException) {
            // the client went away
        }
    }

    private fun forward(request: Request): ByteArray =
        Socket(InetAddress.getLoopbackAddress(), upstreamPort).use { upstream ->
            upstream.getOutputStream().write(request.bytes)
            upstream.getOutputStream().flush()
            upstream.getInputStream().readAllBytes()
        }

    private class Request(val line: String, val bytes: ByteArray)

    private companion object {
        val CRLF = "\r\n".toByteArray(StandardCharsets.ISO_8859_1)
        val HEAD_END = "\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1)

        /** The server's response (closed at its end) told as one that keeps the connection: its body by length. */
        fun keptAlive(response: ByteArray): ByteArray {
            val end = indexOf(response, 0, HEAD_END)
            if (end < 0) throw IOException("response without a head")
            val lines = String(response, 0, end, StandardCharsets.ISO_8859_1).split("\r\n")
            var body = response.copyOfRange(end + 4, response.size)
            val out = StringBuilder(lines[0]).append("\r\n")
            for (line in lines.drop(1)) {
                val name = line.substringBefore(':', "").trim().lowercase()
                if (name == "transfer-encoding") {
                    body = dechunked(body)
                } else if (name != "connection" && name != "content-length") {
                    out.append(line).append("\r\n")
                }
            }
            out.append("Content-Length: ").append(body.size).append("\r\n\r\n")
            return out.toString().toByteArray(StandardCharsets.ISO_8859_1) + body
        }

        fun dechunked(body: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            var at = 0
            while (true) {
                val lineEnd = indexOf(body, at, CRLF)
                val size = String(body, at, lineEnd - at, StandardCharsets.ISO_8859_1).substringBefore(';').trim().toInt(16)
                if (size == 0) return out.toByteArray()
                out.write(body, lineEnd + 2, size)
                at = lineEnd + 2 + size + 2
            }
        }

        fun indexOf(data: ByteArray, from: Int, what: ByteArray): Int {
            outer@ for (i in from..data.size - what.size) {
                for (j in what.indices) if (data[i + j] != what[j]) continue@outer
                return i
            }
            return -1
        }

        /** One request off the client connection, rewritten with `Connection: close`; `null` at its end. */
        fun readRequest(input: InputStream): Request? {
            val head = ByteArrayOutputStream()
            var matched = 0
            while (matched < 4) {
                val b = input.read()
                if (b < 0) return null
                head.write(b)
                matched = if (b == (if (matched % 2 == 0) '\r'.code else '\n'.code)) matched + 1 else if (b == '\r'.code) 1 else 0
            }
            val lines = head.toString(StandardCharsets.ISO_8859_1).split("\r\n")
            val out = StringBuilder(lines[0]).append("\r\n")
            var length = 0
            for (line in lines.drop(1)) {
                if (line.isEmpty()) continue
                val name = line.substringBefore(':', "").trim().lowercase()
                if (name == "connection") continue
                if (name == "content-length") length = line.substringAfter(':').trim().toInt()
                if (name == "transfer-encoding") throw IOException("chunked request bodies are not supported: ${lines[0]}")
                out.append(line).append("\r\n")
            }
            out.append("Connection: close\r\n\r\n")
            val body = input.readNBytes(length)
            return Request(lines[0].substringBeforeLast(' '), out.toString().toByteArray(StandardCharsets.ISO_8859_1) + body)
        }
    }
}
