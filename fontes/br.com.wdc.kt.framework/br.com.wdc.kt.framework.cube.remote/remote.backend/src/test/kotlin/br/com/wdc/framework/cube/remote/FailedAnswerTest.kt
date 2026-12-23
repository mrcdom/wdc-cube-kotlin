package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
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
import kotlin.test.assertNotNull
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The browser view's keep-alive (its event 2): a request, answered like any other. */
private const val KEEP_ALIVE = "${RemoteBrowserPresenter.BROWSER_VSID}:2"

/**
 * An answer that could not be built, or sent, gives the client nothing: every view it held waits for the next answer,
 * the views found while writing it included.
 */
class FailedAnswerTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    private class PageScope : Scope() {
        companion object {
            const val CLASS_ID = "fa0000000001"
        }

        var content: Scope? by prop(null)
    }

    private class PanelScope : Scope() {
        companion object {
            const val CLASS_ID = "fa0000000002"
        }

        var name: String? by prop(null)
    }

    /** A scope whose writing fails while [broken] is set. */
    private class BrokenScope : Scope() {
        companion object {
            const val CLASS_ID = "fa0000000003"
        }

        var broken = true

        override fun write(
            instanceId: String,
            json: ExtensibleObjectOutput,
            since: Long?,
            viewIdOf: ((field: String, scope: Scope) -> String)?,
        ): Written? {
            check(!broken) { "the scope could not be written" }
            return super.write(instanceId, json, since, viewIdOf)
        }
    }

    private class PageApplication(id: String) : CubeApplication(listOf(TEST_ROOT)), RemoteApplication {
        val page = PageScope()

        override val remote = RemoteApplicationSupport(
            id,
            this,
            content = page,
        security = TEST_SECURITY,
    )

        override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
            logger.error(message, e)
        }

        override fun updateHistory() = remote.updateHistory()

        override fun release() {
            remote.release()
            super.release()
        }
    }

    private val registry = RemoteApplicationRegistry(TEST_SECURITY, ::PageApplication)
    private val app = registry.getOrCreate("failed-answer", emptyMap()) as PageApplication
    private val got = ArrayList<String>()
    private var failing = false

    init {
        app.remote.wsSession = object : WebSocketConnection {
            override fun close(code: Int, reason: String) {}
            override fun sendText(text: String) {
                if (failing) throw IOException("Broken pipe")
                got += text
            }
        }
        val key = java.security.KeyPairGenerator.getInstance("EC")
            .apply { initialize(java.security.spec.ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        app.remote.sendResponse(
            mapOf(
                "requestId" to -1.0,
                "clientKey" to java.util.Base64.getEncoder().encodeToString(key.public.encoded),
                "protocol" to RemoteProtocol.VERSION,
            ),
        )
    }

    @AfterTest
    fun release() = app.release()

    private fun keepAlive(requestId: Double) = app.remote.sendResponse(mapOf("requestId" to requestId, "event" to listOf(KEEP_ALIVE)))

    /** The scopes of the last answer, by view id. */
    private fun lastScopes(): Map<String, JsonObject> = JsonParser.parseString(got.last()).asJsonObject["scopes"]
        ?.asJsonArray?.map { it.asJsonObject }?.associateBy { it["#"].asString.substringBefore(':') }.orEmpty()

    @Test
    fun aViewFound_whileWritingAnAnswerThatCouldNotBeSent_goesInTheNextOne() {
        failing = true
        app.page.content = PanelScope().apply { name = "first" }
        assertFailsWith<IOException> { keepAlive(0.0) }

        failing = false
        keepAlive(1.0)
        val scopes = lastScopes()
        assertTrue(scopes.keys.containsAll(setOf("fa0000000001", "fa0000000002")), got.last())
        assertEquals("first", scopes.getValue("fa0000000002")["name"]?.asString)
    }

    @Test
    fun theViewsOfAnAnswerThatCouldNotBeBuilt_goInTheNextOne() {
        val broken = BrokenScope()
        app.page.content = broken
        assertFailsWith<IOException> { keepAlive(0.0) }

        broken.broken = false
        keepAlive(1.0)
        assertTrue(lastScopes().keys.containsAll(setOf("fa0000000001", "fa0000000003")), got.last())
    }

    @Test
    fun aMessageBuiltWhileANavigationStarted_doesNotGo_andItsViewsGoAgainWhole() {
        app.page.content = PanelScope().apply { name = "first" }
        keepAlive(0.0)
        val sent = got.size

        (app.page.content as PanelScope).name = "second"
        // the count read when the screen was checked: a navigation started since
        val ws = assertNotNull(app.remote.wsSession)
        assertFalse(app.remote.send(ws, 0L, app.remote.liveViews(), navigations = app.navigationsStarted - 1))
        assertEquals(sent, got.size, "the message did not go")

        keepAlive(1.0)
        val panel = lastScopes().getValue("fa0000000002")
        assertFalse(panel.has("~"), "whole, not a patch: ${got.last()}")
        assertEquals("second", panel["name"]?.asString)
    }
}
