package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.ClientInputException
import com.google.gson.JsonParser
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The browser view's keep-alive (its event 2): a request, answered like any other. */
private const val KEEP_ALIVE = "${RemoteBrowserPresenter.BROWSER_VSID}:2"

/** A client message and its answer, through the session alone (no socket server). */
class RemoteProtocolTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    private val registry = RemoteApplicationRegistry(TEST_SECURITY, ::TestRemoteApplication)
    private val sent = ArrayList<String>()
    private val app = registry.getOrCreate("protocol-test", emptyMap()) as TestRemoteApplication

    init {
        app.remote.wsSession = object : WebSocketConnection {
            override fun close(code: Int, reason: String) {}
            override fun sendText(text: String) {
                sent += text
            }
        }
    }

    /** A new P-256 public key, as a client sends it (Base64 SubjectPublicKeyInfo). */
    private fun newClientKey(): String {
        val pair = java.security.KeyPairGenerator.getInstance("EC")
            .apply { initialize(java.security.spec.ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        return java.util.Base64.getEncoder().encodeToString(pair.public.encoded)
    }

    /**
     * The handshake every client starts with: its key and the version it speaks. With [start], the first message after
     * it too, which brings what the client kept (nothing here) and starts the session: its answer brings the screen.
     */
    private fun hello(protocol: Any? = RemoteProtocol.VERSION, start: Boolean = protocol == RemoteProtocol.VERSION) {
        val request = mutableMapOf<String, Any?>("requestId" to 0.0, "clientKey" to newClientKey())
        if (protocol != null) request["protocol"] = protocol
        send(request)
        if (start) send(firstMessage())
    }

    /** The first message after a handshake: the keep-alive, with what the client kept (nothing). */
    private fun firstMessage(requestId: Double = 0.0) =
        mapOf("requestId" to requestId, "event" to listOf("${RemoteBrowserPresenter.BROWSER_VSID}:2"), "storage" to emptyMap<String, Any?>())

    @AfterTest
    fun release() = app.release()

    private fun send(request: Map<String, Any?>) = app.remote.sendResponse(request)

    private fun lastAnswer() = JsonParser.parseString(sent.last()).asJsonObject

    @Test
    fun aPing_isOneMoreFieldTheHostDoesNotKnow_andTheMessageRunsAsAny() {
        hello()
        send(mapOf("requestId" to 1.0, "ping" to "yes", "event" to listOf("${RemoteBrowserPresenter.BROWSER_VSID}:2")))
        assertEquals(1, lastAnswer()["requestId"].asInt, "answered as the request it is")
        assertTrue(!lastAnswer().has("ping"), "and the host says nothing of it")
    }

    @Test
    fun aKeepAlive_duringAnActionOutsideARequest_isAnsweredAtOnce() {
        hello()
        val answers = sent.size
        val holding = kotlinx.coroutines.CompletableDeferred<Unit>()
        val going = kotlinx.coroutines.CompletableDeferred<Unit>()
        // an action of the application that no request of the client's started (a load's answer, say), still running
        val action = kotlin.concurrent.thread(isDaemon = true) {
            kotlinx.coroutines.runBlocking { app.runAction { holding.complete(Unit); going.await() } }
        }
        kotlinx.coroutines.runBlocking { holding.await() }

        val keepAlive = kotlin.concurrent.thread(isDaemon = true) { send(firstMessage(requestId = 1.0)) }
        keepAlive.join(5_000)
        assertTrue(!keepAlive.isAlive, "answered while the action runs")
        assertEquals(answers + 1, sent.size)
        assertEquals(1, lastAnswer()["requestId"].asInt)

        going.complete(Unit)
        action.join(5_000)
    }

    @Test
    fun theFirstMessageAfterTheHandshake_bringsTheBrowser_theRootScope_andASignedAddress() {
        hello(start = false)
        assertTrue(lastAnswer().has("serverKey"), "the handshake's answer gives the key")
        assertTrue(!lastAnswer().has("scopes") && !lastAnswer().has("uri"), "and nothing of a session not started")

        // the session goes where the client is with the first message after the handshake (it brings the storage),
        // which is answered even when it changed nothing
        send(mapOf("requestId" to 1.0))
        val answer = lastAnswer()
        assertEquals(1, answer["requestId"].asInt)
        val scopes = answer["scopes"].asJsonArray.map { it.asJsonObject }
        val browser = scopes.first { it["#"].asString == RemoteBrowserPresenter.BROWSER_VSID }
        assertEquals("0123456789ab:1", browser["contentViewId"].asString)
        assertTrue(scopes.any { it["#"].asString == "0123456789ab:1" }, "the page goes in the same message")
        assertTrue(answer["uri"].asString.contains("sign="), "the address is signed: ${answer["uri"]}")
    }

    @Test
    fun anEvent_runsTheActionBoundToItsCode_andAnAnswerFollows() {
        hello()
        send(mapOf("requestId" to 1.0))
        app.alertUnexpectedError(Log.getLogger("test"), "Buying a product", IllegalStateException())

        // 1 on the browser's view: the alert's OK
        send(mapOf("requestId" to 2.0, "event" to listOf("${RemoteBrowserPresenter.BROWSER_VSID}:1")))

        assertNull(app.remote.browser.scope.alertMessage)
        assertEquals(2, lastAnswer()["requestId"].asInt)
    }

    @Test
    fun theAlert_carriesOnlyTheCause_andWhatFailedStaysInTheLog() {
        // as in the Java framework: the client words the alert; its only argument is the cause's message
        hello()
        send(mapOf("requestId" to 1.0))
        app.alertUnexpectedError(Log.getLogger("test"), "Buying a product", IllegalStateException("connection refused"))

        send(mapOf("requestId" to 2.0, "event" to listOf(KEEP_ALIVE)))
        assertEquals("""{"id":-1,"args":["connection refused"]}""", browserAlert().toString())

        // without a cause's message, there is no argument
        send(mapOf("requestId" to 3.0, "event" to listOf("${RemoteBrowserPresenter.BROWSER_VSID}:1")))
        app.alertUnexpectedError(Log.getLogger("test"), "Buying a product", IllegalStateException())
        send(mapOf("requestId" to 4.0, "event" to listOf(KEEP_ALIVE)))
        assertEquals("""{"id":-1,"args":[]}""", browserAlert().toString())
    }

    private fun browserAlert() = lastAnswer()["scopes"].asJsonArray.map { it.asJsonObject }
        .first { it["#"].asString == RemoteBrowserPresenter.BROWSER_VSID }["alertMessage"]

    @Test
    fun anAddressWithAWrongSignature_isNotFollowed_andTheClientIsCorrected() = kotlinx.coroutines.runBlocking {
        hello()
        send(mapOf("requestId" to 1.0))
        val signed = app.remote.uri!!

        app.remote.safeGo("somewhere?sign=forged")
        send(mapOf("requestId" to 2.0, "event" to listOf(KEEP_ALIVE)))

        assertEquals(signed, lastAnswer()["uri"].asString)
    }

    @Test
    fun aClientKey_isAnsweredWithTheHostsKey_onceAndOnlyOnce() {
        send(mapOf("requestId" to 1.0, "clientKey" to newClientKey(), "protocol" to RemoteProtocol.VERSION))
        assertTrue(lastAnswer().has("serverKey"), "the host answers the handshake")
        assertEquals(RemoteProtocol.VERSION, lastAnswer()["protocol"].asInt, "with the version it speaks")
        assertTrue(app.remote.dataSecurity.ready)

        send(mapOf("requestId" to 2.0, "event" to listOf(KEEP_ALIVE)))
        assertTrue(!lastAnswer().has("serverKey"), "only the answer to the handshake carries it")
        assertTrue(!lastAnswer().has("protocol"))
    }

    @Test
    fun aRequestWithAnEvent_isAnswered_evenWhenItsActionChangedNothing_once() {
        hello()
        val browser = RemoteBrowserPresenter.BROWSER_VSID
        val before = sent.size

        // 2 on the browser's view: the keep-alive, which changes nothing
        send(mapOf("requestId" to 1.0, "event" to listOf("$browser:2")))

        assertEquals(before + 1, sent.size, "the client waits for the answer to what its user did")
        assertEquals(1, lastAnswer()["requestId"].asInt)
        assertTrue(!lastAnswer().has("scopes"), sent.last())

        // sent again (after a socket dropped), it is not run again, and gets no answer of its own
        send(mapOf("requestId" to 1.0, "event" to listOf("$browser:2")))
        // and a message with no event has nothing to be answered
        send(mapOf("requestId" to 2.0))
        assertEquals(before + 1, sent.size)
    }

    @Test
    fun anAnswerThatCouldNotBeSent_takesNothingAwayFromTheNextOne() {
        val got = ArrayList<String>()
        var failing = true
        app.remote.wsSession = object : WebSocketConnection {
            override fun close(code: Int, reason: String) {}
            override fun sendText(text: String) {
                if (failing) throw java.io.IOException("Broken pipe")
                got += text
            }
        }

        // the answer to the handshake does not go out
        kotlin.test.assertFailsWith<java.io.IOException> { hello(start = false) }

        // the next answer on that connection still owes the client the host's key and version
        failing = false
        send(mapOf("requestId" to 1.0, "event" to listOf(KEEP_ALIVE)))
        val answer = JsonParser.parseString(got.single()).asJsonObject
        assertTrue(answer.has("serverKey"), got.single())
        assertEquals(RemoteProtocol.VERSION, answer["protocol"].asInt)

        // and once it went out, it is owed no more
        send(mapOf("requestId" to 2.0, "event" to listOf(KEEP_ALIVE)))
        assertTrue(!JsonParser.parseString(got.last()).asJsonObject.has("serverKey"))
    }

    // :: The protocol's version

    @Test
    fun aHandshakeOfAnotherVersion_isRefused_withTheVersionsTheHostSpeaks() {
        hello(protocol = RemoteProtocol.VERSION + 1)
        assertEquals(RemoteProtocol.UNSUPPORTED, lastAnswer()["error"].asString)
        assertEquals(listOf(RemoteProtocol.VERSION), lastAnswer()["protocols"].asJsonArray.map { it.asInt })
        assertTrue(!lastAnswer().has("serverKey"), "no key for a client the host cannot talk to")
        assertTrue(!app.remote.dataSecurity.ready)
    }

    @Test
    fun aHandshakeWithoutAVersion_isRefused() {
        hello(protocol = null)
        assertEquals(RemoteProtocol.UNSUPPORTED, lastAnswer()["error"].asString)
    }

    @Test
    fun aMessageBeforeAnAcceptedHandshake_isRefused_andNothingRuns() {
        send(mapOf("requestId" to 1.0, "event" to listOf("${RemoteBrowserPresenter.BROWSER_VSID}:2")))
        assertEquals(RemoteProtocol.UNSUPPORTED, lastAnswer()["error"].asString)
        assertTrue(!lastAnswer().has("scopes"), "nothing was read")

        // a refused client stays refused, even with the right version later only through a new handshake
        hello()
        send(mapOf("requestId" to 2.0, "event" to listOf(KEEP_ALIVE)))
        assertTrue(!lastAnswer().has("error"))
    }

    // :: A page that says whether it is a new one

    /** The handshake of a page that saw no request answered, saying — or not ([newPage] `null`) — whether it is new. */
    private fun helloOfAPageWithNoAnswer(newPage: Boolean?) {
        val request = mutableMapOf<String, Any?>(
            "requestId" to -1.0,
            "clientKey" to newClientKey(),
            "protocol" to RemoteProtocol.VERSION,
        )
        if (newPage != null) request["newPage"] = newPage
        send(request)
    }

    /** Sends the browser's keep-alive under [requestId]; whether it was answered — a request that runs always is. */
    private fun runs(requestId: Int): Boolean {
        val before = sent.size
        send(mapOf("requestId" to requestId.toDouble(), "event" to listOf("${RemoteBrowserPresenter.BROWSER_VSID}:2")))
        return sent.size > before
    }

    @Test
    fun aPageThatReconnectsBeforeAnyAnswerReachedIt_isToldTheLastRequestRun_andItsRequestsDoNotRunAgain() {
        helloOfAPageWithNoAnswer(newPage = true)
        assertEquals(-1, lastAnswer()["requestId"].asInt)
        assertTrue(runs(0) && runs(1), "the page's first requests run")

        // its socket dropped before any answer reached it: it still knows of none, but it is not a new page
        helloOfAPageWithNoAnswer(newPage = false)

        assertEquals(1, lastAnswer()["requestId"].asInt, "what the page may drop from its queue")
        assertTrue(!runs(0) && !runs(1), "sent again, they are not run again")
        assertTrue(runs(2))
    }

    @Test
    fun aPageThatSaysItIsNew_countsFromTheStart_andSoDoesOneWithNoAnswerThatDoesNotSay() {
        helloOfAPageWithNoAnswer(newPage = true)
        assertTrue(runs(0) && runs(1))
        helloOfAPageWithNoAnswer(newPage = false)
        assertTrue(!runs(1), "the count was kept")

        // the page reloads, and keeps its session: the new page's requests are not the ones that ran
        helloOfAPageWithNoAnswer(newPage = true)
        assertEquals(-1, lastAnswer()["requestId"].asInt)
        assertTrue(runs(0))

        // a client from before the field existed: no answer seen is a new page
        assertTrue(runs(1))
        helloOfAPageWithNoAnswer(newPage = null)
        assertEquals(-1, lastAnswer()["requestId"].asInt)
        assertTrue(runs(0))
    }

    // :: What a client gets wrong

    @Test
    fun aRequestId_isAWholeNumberFromZeroToTheLargestEveryClientRepresents() {
        assertEquals(0L, RemoteProtocol.requestIdOf(0.0))
        assertEquals(7L, RemoteProtocol.requestIdOf(7))
        assertEquals(RemoteProtocol.MAX_REQUEST_ID, RemoteProtocol.requestIdOf(9007199254740991.0))
        for (bad in listOf<Any?>(null, -1.0, 1.5, 1e20, Double.NaN, Double.POSITIVE_INFINITY, "3", true)) {
            assertNull(RemoteProtocol.requestIdOf(bad), "$bad")
        }
    }

    @Test
    fun aMessageOutOfTheProtocolsShape_isToldApart() {
        val key = newClientKey()
        for (fine in listOf<Map<String, Any?>>(
            mapOf("requestId" to 3.0, "event" to listOf("a:1:2")),
            mapOf("requestId" to -1.0, "clientKey" to key, "protocol" to 1.0),
            mapOf("requestId" to -1.0, "clientKey" to key, "protocol" to 1.0, "newPage" to false),
            // a version this host cannot read is answered (unsupported), not discarded
            mapOf("requestId" to 0.0, "clientKey" to key, "protocol" to "2.0"),
        )) assertNull(RemoteProtocol.malformed(fine), "$fine")

        for (bad in listOf<Map<String, Any?>?>(
            null,
            mapOf("requestId" to 1e20),
            mapOf("requestId" to "1"),
            mapOf("requestId" to null),
            mapOf("requestId" to -1.0), // the new page's id, outside a handshake
            mapOf("requestId" to -1.0, "clientKey" to " "), // a blank key is no handshake
            mapOf("event" to listOf(KEEP_ALIVE)), // every message has its id
            mapOf("requestId" to 1.0, "event" to "a:1:2"),
            mapOf("requestId" to 1.0, "event" to listOf("a:1:2", 7.0)),
            mapOf("requestId" to -1.0, "clientKey" to key, "protocol" to 1.0, "newPage" to "true"),
            mapOf("requestId" to -1.0, "clientKey" to key, "protocol" to 1.0, "newPage" to null),
            mapOf("requestId" to 1.0, "clientKey" to 5.0),
        )) assertTrue(RemoteProtocol.malformed(bad) != null, "$bad")
    }

    @Test
    fun whatTheClientGetsWrong_isDiscarded_withNoAlert_andTheSessionGoesOn() {
        hello()
        send(mapOf("requestId" to 1.0))
        val browser = RemoteBrowserPresenter.BROWSER_VSID

        // an event code no action is bound to, one that is no number, form data that is no object, a value that does
        // not convert, and an id past every client's integers
        send(mapOf("requestId" to 2.0, "event" to listOf("$browser:99")))
        send(mapOf("requestId" to 3.0, "event" to listOf("$browser:abc")))
        send(mapOf("requestId" to 4.0, "event" to listOf("$browser:2"), browser to "not an object"))
        send(mapOf("requestId" to 5.0, "event" to listOf("$browser:-2"), browser to mapOf("p.path" to listOf(1.0))))
        send(mapOf("requestId" to 1e20, "event" to listOf("$browser:2")))

        assertEquals(emptyList<String>(), app.alerts, "none of it is a failure of the host, or the user's doing")
        assertNull(app.remote.browser.scope.alertMessage)

        // and the next request still runs: the id past the range did not become the last one run
        app.alertUnexpectedError(Log.getLogger("test"), "shown", IllegalStateException())
        send(mapOf("requestId" to 6.0, "event" to listOf("$browser:1")))
        assertNull(app.remote.browser.scope.alertMessage, "the alert's OK ran")
        assertEquals(6, lastAnswer()["requestId"].asInt)
    }

    @Test
    fun anAlertArgumentThatIsNull_goesAsAnEmptyText() {
        hello()
        app.remote.browser.alert({}, 3, null, "x")
        assertEquals(listOf("", "x"), app.remote.browser.scope.alertMessage?.args)
    }

    // :: A client that goes away

    @Test
    fun whenTheClientDropsUnderTheAnswer_whatItDidNotGetWaitsForItsNextConnection() {
        hello()
        send(mapOf("requestId" to 1.0))
        app.alertUnexpectedError(Log.getLogger("test"), "shown", IllegalStateException())
        val dead = object : WebSocketConnection {
            override fun close(code: Int, reason: String) {}
            override fun sendText(text: String): Unit = throw java.io.IOException("Broken pipe")
        }
        app.remote.attach(dead)
        kotlin.test.assertFailsWith<java.io.IOException> { send(mapOf("requestId" to 2.0, "event" to listOf(KEEP_ALIVE))) }

        // the client reconnects: the browser's view, which it never got, comes with the next answer
        val after = ArrayList<String>()
        assertTrue(app.remote.detach(dead))
        app.remote.attach(object : WebSocketConnection {
            override fun close(code: Int, reason: String) {}
            override fun sendText(text: String) {
                after += text
            }
        })
        send(mapOf("requestId" to 3.0, "event" to listOf(KEEP_ALIVE)))
        val scopes = JsonParser.parseString(after.last()).asJsonObject["scopes"].asJsonArray.map { it.asJsonObject }
        assertTrue(scopes.any { it["#"].asString == RemoteBrowserPresenter.BROWSER_VSID && it.has("alertMessage") }, after.last())
    }

    @Test
    fun withNoConnection_aMessageIsRunAndNothingIsSent_andNothingFails() {
        hello()
        app.remote.wsSession = null
        send(mapOf("requestId" to 1.0, "event" to listOf(KEEP_ALIVE))) // the client went away while its message ran
        assertEquals(emptyList<String>(), app.alerts)
    }

    @Test
    fun aConnectionThatClosesAfterANewerOneTookItsPlace_leavesTheNewerOneAttached() {
        val older = object : WebSocketConnection {
            override fun close(code: Int, reason: String) {}
            override fun sendText(text: String) = Unit
        }
        val newer = object : WebSocketConnection {
            override fun close(code: Int, reason: String) {}
            override fun sendText(text: String) = Unit
        }
        app.remote.attach(older)
        app.remote.attach(newer)
        assertTrue(!app.remote.detach(older), "the close of the old one comes late")
        assertTrue(app.remote.wsSession === newer)
        assertTrue(app.remote.detach(newer))
        assertNull(app.remote.wsSession)
    }

    @Test
    fun aSessionLetGoOfForBeingIdle_takesNoConnection_andOneWithAConnectionIsNotLetGoOf() {
        assertTrue(!app.remote.claimIfIdle(), "connected: its client is here")
        assertTrue(!registry.releaseIdle("protocol-test"))

        val idle = registry.getOrCreate("idle-session", emptyMap())
        val heard = ArrayList<String>()
        registry.onCreated { heard += it }.let { listening ->
            try {
                // its client connects to it again: told like a session made here, for the other instances to let go
                registry.arrived("idle-session")
                assertEquals(listOf("idle-session"), heard)
                registry.arrived("no-such-session")
                assertEquals(listOf("idle-session"), heard)
                    } finally {
                listening.remove()
            }
        }
        assertTrue(idle.remote.claimIfIdle())
        val late = object : WebSocketConnection {
            override fun close(code: Int, reason: String) {}
            override fun sendText(text: String) = Unit
        }
        assertTrue(!idle.remote.attach(late), "let go of: a connection that comes now makes the session anew")
        idle.release()
        assertNull(registry.get("idle-session"))
    }

    // :: Whose connection a message came on

    private class Line : WebSocketConnection {
        override fun close(code: Int, reason: String) {}
        val got = ArrayList<String>()
        override fun sendText(text: String) {
            got += text
        }
    }

    private fun helloOn(line: Line, requestId: Double = -1.0) = app.remote.receive(
        line,
        mapOf("requestId" to requestId, "clientKey" to newClientKey(), "protocol" to RemoteProtocol.VERSION),
    )

    @Test
    fun aConnectionBecomesTheSessions_withItsHandshake_andANewOneGetsEveryViewAgain() {
        val first = Line()
        assertTrue(helloOn(first))
        assertTrue(app.remote.wsSession === first)
        assertTrue(app.remote.receive(first, firstMessage()))
        assertTrue(first.got.last().contains("0123456789ab:1"))

        // the client reconnects: what was sent to the old socket may never have arrived
        val second = Line()
        assertTrue(helloOn(second, requestId = 0.0))
        assertTrue(app.remote.wsSession === second)
        val scopes = JsonParser.parseString(second.got.single()).asJsonObject["scopes"].asJsonArray.map { it.asJsonObject["#"].asString }
        assertEquals(setOf(RemoteBrowserPresenter.BROWSER_VSID, "0123456789ab:1"), scopes.toSet(), "every view, though none changed")

        // a message of the connection it replaced, still on its way, is not read
        app.alertUnexpectedError(Log.getLogger("test"), "shown", IllegalStateException())
        app.remote.receive(first, mapOf("requestId" to 1.0, "event" to listOf("${RemoteBrowserPresenter.BROWSER_VSID}:1")))
        assertTrue(app.remote.browser.scope.alertMessage != null, "the alert's OK did not run")
        assertEquals(2, first.got.size)
        // nor does its late handshake... which would be this connection taking the session back: the transport does
        // not hand over a replaced connection's messages; here, only a handshake changes whose the session is
        app.remote.receive(second, mapOf("requestId" to 1.0, "event" to listOf("${RemoteBrowserPresenter.BROWSER_VSID}:1")))
        assertNull(app.remote.browser.scope.alertMessage)
    }

    @Test
    fun beforeItsHandshake_aConnectionIsToldTheHostCannotTalkToIt_andNothingRuns() {
        val line = Line()
        assertTrue(app.remote.wsSession == null || app.remote.detach(app.remote.wsSession!!))
        assertTrue(app.remote.receive(line, mapOf("requestId" to 0.0, "event" to listOf("${RemoteBrowserPresenter.BROWSER_VSID}:2"))))
        assertEquals(RemoteProtocol.UNSUPPORTED, JsonParser.parseString(line.got.single()).asJsonObject["error"].asString)
        assertNull(app.remote.wsSession, "and it is not the session's connection")
    }

    @Test
    fun aSessionLetGoOf_handsNoMessageOver_soItsClientGetsANewOne() {
        val idle = registry.getOrCreate("claimed-session", emptyMap())
        assertTrue(registry.releaseIfIdle(idle))
        assertNull(registry.get("claimed-session"), "it leaves the registry at once")
        assertTrue(!idle.remote.receive(Line(), mapOf("requestId" to -1.0, "clientKey" to newClientKey(), "protocol" to 1)))
        assertTrue(!registry.releaseIfIdle(idle), "released once")
    }

    @Test
    fun aSyncThatFails_isToldAsAnEventsFailureIs_andTheMessageGoesOn() {
        hello()
        send(mapOf("requestId" to 1.0))
        app.remote.browser.scope.onSync { error("the application's own failure") }
        send(mapOf("requestId" to 2.0, "event" to listOf(KEEP_ALIVE), RemoteBrowserPresenter.BROWSER_VSID to mapOf("x" to 1.0)))
        assertEquals(listOf("During the form data of ${RemoteBrowserPresenter.BROWSER_VSID}"), app.alerts)
        assertEquals(2, lastAnswer()["requestId"].asInt, "the message was answered")
    }

    // :: What brings the views again

    /** The ids of the scopes the last answer carries. */
    private fun scopesOfTheLastAnswer(): List<String> =
        lastAnswer()["scopes"].asJsonArray.map { it.asJsonObject["#"].asString }

    @Test
    fun aPageThatStarts_orNamesAViewTheHostNoLongerHas_getsEveryViewAgain_thoughNoneChanged() {
        val browser = RemoteBrowserPresenter.BROWSER_VSID
        val everyView = setOf(browser, "0123456789ab:1")
        hello()
        send(mapOf("requestId" to 1.0, "event" to listOf(KEEP_ALIVE)))
        assertTrue(!lastAnswer().has("scopes"), "nothing changed since the handshake")

        // -1 on the browser's view: the page started (again), where its address says
        send(mapOf("requestId" to 2.0, "event" to listOf("$browser:-1"), browser to mapOf("p.path" to "")))
        assertEquals(2, lastAnswer()["requestId"].asInt)
        assertEquals(everyView, scopesOfTheLastAnswer().toSet())

        // an event of a view released long ago: the client lost track of what is on screen
        send(mapOf("requestId" to 3.0, "event" to listOf("0123456789ab:9:1")))
        assertEquals(3, lastAnswer()["requestId"].asInt)
        assertEquals(everyView, scopesOfTheLastAnswer().toSet())
        assertEquals(emptyList<String>(), app.alerts)
    }

    @Test
    fun whenAViewDoesNotTakeWhatWasTyped_itIsDrawnAgainAsItIs() {
        val page = "0123456789ab:1"
        hello()

        // the client's mistake: discarded, no alert, and the client gets the view as the host has it
        app.page.onSync { throw ClientInputException("not what this view takes") }
        send(mapOf("requestId" to 1.0, page to mapOf("x" to 1.0)))
        assertEquals(1, lastAnswer()["requestId"].asInt)
        assertEquals(listOf(page), scopesOfTheLastAnswer())
        assertEquals(emptyList<String>(), app.alerts)

        // the application's own failure: told in the alert, and the view goes along
        app.page.onSync { error("the application's own failure") }
        send(mapOf("requestId" to 2.0, page to mapOf("x" to 1.0)))
        assertEquals(setOf(RemoteBrowserPresenter.BROWSER_VSID, page), scopesOfTheLastAnswer().toSet())
        assertEquals(listOf("During the form data of $page"), app.alerts)
    }

    @Test
    fun theKeepAliveOfAnOpenPage_givesTheSessionMoreLife() {
        hello()
        app.remote.expireMoment = 0

        // 2 on the browser's view: the page is still open
        send(mapOf("requestId" to 1.0, "event" to listOf("${RemoteBrowserPresenter.BROWSER_VSID}:2")))

        assertTrue(app.remote.expireMoment > System.currentTimeMillis())
    }
}
