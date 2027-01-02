package br.com.wdc.framework.api

import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.http.HttpTimeoutException
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** The JVM's transport against a server that answers by hand: the answer, one that stalls, and a caller that leaves. */
class JdkApiTransportTest {

    private val server = ServerSocket(0)

    /** The request's first line, once it came. */
    private val asked = CompletableFuture<String>()

    /** Completes when the client closed its connection. */
    private val closed = CompletableFuture<Unit>()

    private val base = URI("http://localhost:${server.localPort}/")

    @AfterTest
    fun close() = server.close()

    private fun answering(text: String) = thread(isDaemon = true) {
        server.accept().use { socket: Socket ->
            val lines = socket.getInputStream().bufferedReader()
            val first = lines.readLine()
            while (lines.readLine().isNotEmpty()) Unit
            socket.getOutputStream().apply { write(text.toByteArray()); flush() }
            asked.complete(first)
            try {
                while (lines.read() >= 0) Unit
            } catch (_: java.io.IOException) {
                // reset by the client: closed too
            }
            closed.complete(Unit)
        }
    }

    @Test
    fun anAnswer_comesWithItsStatusItsHeadersAndItsBody() = runBlocking<Unit> {
        answering("HTTP/1.1 404 Not Found\r\nContent-Length: 2\r\nServer-Timing: total;dur=1\r\n\r\n{}")
        val answer = JdkApiTransport(base).send("GET", "/api/things?x=1", mapOf("Accept" to "application/json"), null)
        assertEquals("GET /api/things?x=1 HTTP/1.1", asked.get(5, TimeUnit.SECONDS))
        assertEquals(404, answer.status)
        assertContentEquals("{}".toByteArray(), answer.body)
    }

    @Test
    fun aBodyThatStalls_isAFailure_andTheConnectionCloses() {
        answering(HALF)
        runBlocking {
            assertFailsWith<HttpTimeoutException> {
                JdkApiTransport(base, Duration.ofMillis(300)).send("GET", "/api/things", emptyMap(), null)
            }
        }
        closed.get(5, TimeUnit.SECONDS)
    }

    @Test
    fun aCallerThatIsCancelled_closesTheConnection() = runBlocking<Unit> {
        answering(HALF)
        val call = launch(Dispatchers.Default) { JdkApiTransport(base).send("GET", "/api/things", emptyMap(), null) }
        asked.get(5, TimeUnit.SECONDS)
        call.cancelAndJoin()
        closed.get(5, TimeUnit.SECONDS)
    }

    private companion object {
        const val HALF = "HTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\nhalf"
    }
}
