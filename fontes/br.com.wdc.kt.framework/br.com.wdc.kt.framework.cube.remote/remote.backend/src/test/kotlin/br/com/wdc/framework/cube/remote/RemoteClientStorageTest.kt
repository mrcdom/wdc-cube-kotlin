package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.Scope
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The browser view's keep-alive (its event 2): a request, answered like any other. */
private const val KEEP_ALIVE = "${RemoteBrowserPresenter.BROWSER_VSID}:2"

/**
 * What a remote session keeps in the user's browser: given back by the client to a session being made, sent to it,
 * ciphered with the connection's key, when the application changes it.
 */
class RemoteClientStorageTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    private class PageScope : Scope() {
        companion object {
            const val CLASS_ID = "c5000000000a"
        }
    }

    private class StoringApplication(id: String) : CubeApplication(listOf(TEST_ROOT)), RemoteApplication {
        override val remote = RemoteApplicationSupport(id, this, content = PageScope(), security = TEST_SECURITY)

        override fun clientSessionStore() = remote.clientStorage.session()

        override fun clientPersistentStore() = remote.clientStorage.persistent()

        override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
            logger.error(message, e)
        }

        override fun updateHistory() = remote.updateHistory()
    }

    private val registry = RemoteApplicationRegistry(TEST_SECURITY, ::StoringApplication)
    private val app = registry.getOrCreate("client-storage", emptyMap()) as StoringApplication
    private val got = ArrayList<String>()
    private var failing = false
    private var client = ChannelClient("client-storage")
    private var requestId = 0.0

    init {
        app.remote.wsSession = object : WebSocketConnection {
            override fun close(code: Int, reason: String) {}
            override fun sendText(text: String) {
                if (failing) throw IOException("Broken pipe")
                got += text
            }
        }
    }

    @AfterTest
    fun release() = app.release()

    /** A handshake of a new connection: the client agrees on the key the host answers with. */
    private fun handshake() {
        client = ChannelClient("client-storage")
        app.remote.sendResponse(
            mapOf(
                "requestId" to requestId++,
                "clientKey" to client.publicKey,
                "protocol" to RemoteProtocol.VERSION,
            ),
        )
        client.agree(last()["serverKey"].asString)
    }

    private fun send(extra: Map<String, Any?> = emptyMap()) =
        app.remote.sendResponse(mapOf("requestId" to requestId++, "event" to emptyList<String>()) + extra)

    private fun keepAlive() = app.remote.sendResponse(mapOf("requestId" to requestId++, "event" to listOf(KEEP_ALIVE)))

    private fun last(): JsonObject = JsonParser.parseString(got.last()).asJsonObject

    /** The storage of the last message, by scope, deciphered with the connection's key; `null` for a removal. */
    private fun lastStorage(): Map<String, Map<String, String?>>? = last()["storage"]?.asJsonObject?.entrySet()?.associate { (scope, entries) ->
        scope to entries.asJsonObject.entrySet().associate { (key, value) ->
            key to if (value.isJsonNull) null else client.decipher(value.asString)
        }
    }

    @Test
    fun whatTheClientKept_isReadByTheSessionBeingMade_beforeItsFirstMessageRuns() {
        handshake()
        send(
            mapOf(
                "storage" to mapOf(
                    "session" to mapOf("cart" to client.cipher("1:2")),
                    "persistent" to mapOf("lang" to client.cipher("en-US")),
                    "persistent-secure" to mapOf("auth.token" to client.cipher("a token")),
                ),
            ),
        )

        assertEquals("1:2", app.clientSessionStore().get("cart"))
        assertEquals("en-US", app.clientPersistentStore().get("lang"))
        assertEquals("a token", app.clientPersistentStore().secure().get("auth.token"))
    }

    @Test
    fun theReservedPrefix_isRefusedByThePlainScopes_whetherTheApplicationWritesItOrTheClientSendsIt() {
        handshake()
        send(
            mapOf(
                "storage" to mapOf(
                    "session" to mapOf("sec.token" to client.cipher("planted")),
                    "persistent" to mapOf("sec.token" to client.cipher("planted")),
                    "persistent-secure" to mapOf("sec.kept" to client.cipher("kept")),
                ),
            ),
        )

        assertNull(app.clientSessionStore().get("sec.token"), "the browser keeps its secure values under the prefix")
        assertNull(app.clientPersistentStore().get("sec.token"))
        assertEquals("kept", app.clientPersistentStore().secure().get("sec.kept"), "the secure scope may use it")
        assertFailsWith<IllegalArgumentException> { app.clientSessionStore().set("sec.token", "x") }
        assertFailsWith<IllegalArgumentException> { app.clientPersistentStore().set("sec.token", "x") }
    }

    @Test
    fun aSessionThatStands_keepsItsOwnCopy_whenTheClientReconnects() {
        handshake()
        send(mapOf("storage" to mapOf("persistent-secure" to mapOf("auth.token" to client.cipher("first")))))

        handshake()
        send(mapOf("storage" to mapOf("persistent-secure" to mapOf("auth.token" to client.cipher("second")))))

        assertEquals("first", app.clientPersistentStore().secure().get("auth.token"))
        // and the client is told its own copy is not the session's
        assertEquals(mapOf("persistent-secure" to mapOf("auth.token" to "first")), lastStorage())
    }

    @Test
    fun aChangeWrittenToASocketThatWasGoingAway_reachesTheClient_afterItReconnects() {
        handshake()
        send(mapOf("storage" to mapOf("session" to mapOf("cart" to client.cipher("1:2")))))

        // written, and lost with the socket: the client never kept it
        app.clientPersistentStore().secure().set("auth.token", "a token")
        app.clientSessionStore().remove("cart")
        keepAlive()

        handshake()
        send(mapOf("storage" to mapOf("session" to mapOf("cart" to client.cipher("1:2")), "persistent" to mapOf("lang" to client.cipher("en-US")))))
        assertEquals(
            mapOf(
                "session" to mapOf("cart" to null),
                "persistent" to mapOf("lang" to null),
                "persistent-secure" to mapOf("auth.token" to "a token"),
            ),
            lastStorage(),
        )

        // what the client has as the session does goes nowhere
        handshake()
        send(mapOf("storage" to mapOf("persistent-secure" to mapOf("auth.token" to client.cipher("a token")))))
        assertFalse(last().has("storage"))
    }

    @Test
    fun aClientThatComesBackHoldingNothing_getsWhatTheSessionKeeps() {
        handshake()
        send(mapOf("storage" to mapOf("session" to mapOf("cart" to client.cipher("1:2")))))
        app.clientPersistentStore().secure().set("auth.token", "a token")
        keepAlive() // written, and lost with the socket

        handshake()
        send() // the page kept nothing
        assertEquals(mapOf("session" to mapOf("cart" to "1:2"), "persistent-secure" to mapOf("auth.token" to "a token")), lastStorage())
    }

    @Test
    fun aValueTheClientHoldsUnreadable_isReplaced_orRemovedWhenTheSessionHasNone() {
        handshake()
        send(mapOf("storage" to mapOf("session" to mapOf("cart" to client.cipher("1:2")))))

        handshake()
        send(mapOf("storage" to mapOf("session" to mapOf("cart" to "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", "odd" to 3))))
        assertEquals(mapOf("session" to mapOf("cart" to "1:2", "odd" to null)), lastStorage())
    }

    @Test
    fun aChangeNotSentYet_isNotUndoneByWhatTheClientKept() {
        handshake()
        app.clientSessionStore().remove("cart") // before the session read what the client kept
        send(mapOf("storage" to mapOf("session" to mapOf("cart" to client.cipher("1:2")))))

        assertNull(app.clientSessionStore().get("cart"))
    }

    @Test
    fun aValueMovingToTheSecureView_leavesThePlainOne() {
        handshake()
        send()
        app.clientPersistentStore().set("auth.token", "plain")
        keepAlive()

        app.clientPersistentStore().secure().set("auth.token", "secret")
        keepAlive()
        assertEquals(mapOf("persistent" to mapOf("auth.token" to null), "persistent-secure" to mapOf("auth.token" to "secret")), lastStorage())
    }

    @Test
    fun aSessionNotStarted_sendsNoViewsOutsideAClientMessage() {
        handshake()
        val before = got.size

        app.remote.flushDirtyViews()

        assertEquals(before, got.size, "nothing before the message that starts the session")
    }

    @Test
    fun aFirstMessageWithoutStorage_closesTheDoor_toALaterOne() {
        handshake()
        send()
        send(mapOf("storage" to mapOf("session" to mapOf("cart" to client.cipher("late")))))

        assertNull(app.clientSessionStore().get("cart"))
    }

    @Test
    fun aValueThatDoesNotDecipher_isLeftOut_andTheOthersAreKept() {
        handshake()
        send(
            mapOf(
                "storage" to mapOf(
                    "session" to mapOf("good" to client.cipher("kept"), "bad" to "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", "odd" to 3),
                ),
            ),
        )

        assertEquals("kept", app.clientSessionStore().get("good"))
        assertNull(app.clientSessionStore().get("bad"))
        assertNull(app.clientSessionStore().get("odd"))
    }

    @Test
    fun aChange_goesInTheNextMessage_cipheredWithTheConnectionsKey_once() {
        handshake()
        send()

        app.clientPersistentStore().secure().set("auth.token", "a token")
        app.clientSessionStore().set("cart", "1:2")
        keepAlive()
        assertEquals(
            mapOf("persistent-secure" to mapOf("auth.token" to "a token"), "session" to mapOf("cart" to "1:2")),
            lastStorage(),
        )

        keepAlive()
        assertFalse(last().has("storage"), "sent once")
    }

    @Test
    fun aRemoval_goesAsNull() {
        handshake()
        send()
        app.clientSessionStore().set("cart", "1:2")
        keepAlive()

        app.clientSessionStore().remove("cart")
        keepAlive()
        assertEquals(mapOf("session" to mapOf("cart" to null)), lastStorage())
    }

    @Test
    fun aChangeMadeBeforeTheHandshake_isNotInItsAnswer_andGoesCipheredWithItsKeyAfter() {
        app.clientSessionStore().set("cart", "1:2")

        handshake()
        assertFalse(last().has("storage"), "the answer that gives the key")

        send()
        assertEquals(mapOf("session" to mapOf("cart" to "1:2")), lastStorage())
    }

    @Test
    fun aChangeInAMessageThatDidNotGo_goesInTheNext_andALaterChangeWins() {
        handshake()
        send()
        app.clientSessionStore().set("a", "1")
        app.clientSessionStore().set("b", "1")
        failing = true
        assertFailsWith<IOException> { keepAlive() }

        failing = false
        app.clientSessionStore().set("b", "2")
        keepAlive()
        assertEquals(mapOf("session" to mapOf("a" to "1", "b" to "2")), lastStorage())
    }

    @Test
    fun aChangeOutsideAClientMessage_goesInTheNextFlush() {
        handshake()
        send()
        val before = got.size

        app.clientSessionStore().set("cart", "1:2")
        app.remote.flushDirtyViews()

        assertTrue(got.size > before)
        assertEquals(mapOf("session" to mapOf("cart" to "1:2")), lastStorage())
    }
}
