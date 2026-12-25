package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.Scope
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A navigation the browser asks for, at the page's start or by its history, that fails shows the alert of an
 * unexpected error, as a failed event does: the page never stays blank without a word. (The navigation of the
 * message a session is made from is another path: a session that cannot start is not kept.)
 */
class FailedBrowserNavigationTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    private class PageScope : Scope() {
        companion object {
            const val CLASS_ID = "fb0000000001"
        }
    }

    private class PageApplication(id: String) : CubeApplication(listOf(TEST_ROOT)), RemoteApplication, RootStep {
        var failing = false

        override val remote = RemoteApplicationSupport(id, this, content = PageScope(), security = TEST_SECURITY)

        override suspend fun atTheRoot(initialization: Boolean) {
            check(!failing) { "the root could not be shown" }
        }

        override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) =
            remote.browser.alertUnexpectedError(logger, message, e)

        override fun updateHistory() = remote.updateHistory()

        override fun release() {
            remote.release()
            super.release()
        }
    }

    private val registry = RemoteApplicationRegistry(TEST_SECURITY, ::PageApplication)
    private val client = TestClient(registry)
    private val app = client.makeSession() as PageApplication
    private val sent = client.open().sent
    private var requests = 0

    init {
        client.hello(requestId = -1.0)
    }

    @AfterTest
    fun release() = app.release()

    /** The browser's event [code] with [path]. */
    private fun browserEvent(code: Int, path: String) {
        val browser = RemoteBrowserPresenter.BROWSER_VSID
        requests++
        client.send(mapOf("requestId" to requests.toDouble(), "event" to listOf("$browser:$code"), browser to mapOf("p.path" to path)))
    }

    private val rootAddress = "page?sign=" + TEST_SECURITY.signAddress("page")

    @Test
    fun aStartThatFails_showsTheAlert_andThePageIsStillDrawn() {
        // the message the session is made from navigates on its own; a page that starts again on it sends -1 later
        browserEvent(-1, rootAddress)
        app.failing = true
        val before = sent.size

        browserEvent(-1, rootAddress)

        assertEquals(RemoteBrowserPresenter.ALERT_UNEXPECTED_ERROR, app.remote.browser.scope.alertMessage?.id)
        assertEquals(listOf("the root could not be shown"), app.remote.browser.scope.alertMessage?.args)
        assertTrue(sent.size > before, "the page got an answer")
    }

    @Test
    fun aHistoryMoveThatFails_showsTheAlert() {
        browserEvent(-1, rootAddress)
        assertNull(app.remote.browser.scope.alertMessage)

        app.failing = true
        browserEvent(-2, rootAddress)

        assertEquals(RemoteBrowserPresenter.ALERT_UNEXPECTED_ERROR, app.remote.browser.scope.alertMessage?.id)
    }
}
