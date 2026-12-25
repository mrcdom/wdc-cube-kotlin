package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.remote.conformance.ConformanceApplication
import com.google.gson.JsonParser
import java.io.IOException
import java.nio.channels.ClosedChannelException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The browser view's keep-alive (its event 2): a request, answered like any other. */
private const val KEEP_ALIVE = "${RemoteBrowserPresenter.BROWSER_VSID}:2"

/** What the host owes its client stays owed when the answer that carried it could not be sent. */
class AnswerNotSentTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    private val registry = RemoteApplicationRegistry(TEST_SECURITY, ::ConformanceApplication)
    private val client = TestClient(registry)
    private val app = client.makeSession()
    private val got = ArrayList<String>()
    private var line = client.open(also = got)

    @AfterTest
    fun release() = app.release()

    private fun send(request: Map<String, Any?>) = client.send(request)

    private fun lastAnswer() = JsonParser.parseString(got.last()).asJsonObject

    private fun handshake(requestId: Double) = client.hello(requestId = requestId, newPage = requestId < 0)

    /** The socket dropped, and the client opens another one, whose messages go where the first's did. */
    private fun reconnect() {
        client.close(line)
        line = client.open(also = got)
    }

    @Test
    fun theViewsReleased_inAnAnswerThatCouldNotBeSent_goInTheNextOne() {
        handshake(-1.0)
        // the first message after the handshake starts the session: its answer brings the screen
        send(mapOf("requestId" to 0.0, "event" to listOf("${RemoteBrowserPresenter.BROWSER_VSID}:2"), "storage" to emptyMap<String, Any?>()))
        val counter = lastAnswer()["scopes"].asJsonArray.map { it.asJsonObject }
            .first { it["#"].asString == RemoteBrowserPresenter.BROWSER_VSID }["contentViewId"].asString

        // a row is added, then removed in a request whose answer does not go out
        send(mapOf("requestId" to 1.0, "event" to listOf("$counter:2"), counter to mapOf("p.label" to "first")))
        val row = lastAnswer()["scopes"].asJsonArray.map { it.asJsonObject["#"].asString }.first { it != counter }
        line.failing = true
        send(mapOf("requestId" to 2.0, "event" to listOf("$row:1")))
        assertEquals(1, line.failedSends.get(), "the answer did not go")

        // the next answer tells the client to drop the row's view
        line.failing = false
        send(mapOf("requestId" to 3.0, "event" to listOf(KEEP_ALIVE)))
        assertEquals(listOf(row), lastAnswer()["releasedViews"].asJsonArray.map { it.asString })

        // once, and no more
        send(mapOf("requestId" to 4.0, "event" to listOf(KEEP_ALIVE)))
        assertEquals(false, lastAnswer().has("releasedViews"))
    }

    @Test
    fun theLiveViews_inAnAnswerToAHandshakeThatCouldNotBeSent_goInTheNextOne() {
        handshake(-1.0)
        send(mapOf("requestId" to 0.0, "event" to listOf("${RemoteBrowserPresenter.BROWSER_VSID}:2"), "storage" to emptyMap<String, Any?>()))
        val counter = lastAnswer()["scopes"].asJsonArray.map { it.asJsonObject }
            .first { it["#"].asString == RemoteBrowserPresenter.BROWSER_VSID }["contentViewId"].asString

        // the page reconnects, and the answer to its handshake does not go out
        reconnect()
        line.failing = true
        handshake(0.0)
        assertEquals(1, line.failedSends.get(), "the answer did not go")

        // the next answer lists the live views
        line.failing = false
        send(mapOf("requestId" to 0.0, "event" to listOf(KEEP_ALIVE)))
        assertEquals(setOf(RemoteBrowserPresenter.BROWSER_VSID, counter), lastAnswer()["activeViews"].asJsonArray.map { it.asString }.toSet())

        // once, and no more
        send(mapOf("requestId" to 1.0, "event" to listOf(KEEP_ALIVE)))
        assertEquals(false, lastAnswer().has("activeViews"))
    }

    @Test
    fun aFailureOfTheSocketItself_isToldApartFromOneOfTheSession() {
        // the client went away: routine, and its user gets no alert once back
        assertTrue(RemoteDispatcher.isDisconnection(IOException("Broken pipe")))
        assertTrue(RemoteDispatcher.isDisconnection(RuntimeException("writing", ClosedChannelException())))
        assertTrue(RemoteDispatcher.isDisconnection(ResponseNotSent(IOException("Connection reset"))))

        // what failed while the session answered comes in the host's own wrapper, which is not the socket's
        assertTrue(!RemoteDispatcher.isDisconnection(ResponseNotSent(IllegalStateException("the application's own"))))
        assertTrue(!RemoteDispatcher.isDisconnection(IllegalStateException("the application's own")))
        assertTrue(!RemoteDispatcher.isDisconnection(null))
    }
}
