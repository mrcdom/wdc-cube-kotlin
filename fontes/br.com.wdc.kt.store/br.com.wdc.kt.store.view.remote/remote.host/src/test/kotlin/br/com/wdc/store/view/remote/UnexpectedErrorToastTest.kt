package br.com.wdc.store.view.remote

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.gson.JsonExtensibleObjectOutput
import br.com.wdc.framework.cube.remote.RemoteBrowserPresenter
import br.com.wdc.store.presentation.presenter.RootScope
import com.google.gson.stream.JsonWriter
import java.io.StringWriter
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * The Store's unexpected error reaches a remote client as the root's toast: the message with the cause in the user's
 * language, never the stack trace, and the count of errors, by which the client shows one toast per error. The
 * browser's alert is not used for it, and the content stays where it was.
 */
class UnexpectedErrorToastTest {

    private val app = RemoteStoreApplication("unexpected-error-toast-test", RemoteStoreApplication.hosting(TEST_SECURITY))
    private val log = Log.getLogger("UnexpectedErrorToastTest")

    @AfterTest
    fun release() = app.release()

    private fun write(scope: br.com.wdc.framework.cube.Scope, id: String): String {
        val out = StringWriter()
        scope.write(id, JsonExtensibleObjectOutput(JsonWriter(out))) { "${RootScope.CLASS_ID}:x" }
        return out.toString()
    }

    private fun rootScope(): String = write(app.rootScope, "${RootScope.CLASS_ID}:1")

    @Test
    fun theClientGetsTheMessageWithTheCause_andTheCount_neverTheStackTrace() {
        app.alertUnexpectedError(log, "Buying a product", IllegalStateException("connection refused"))
        assertEquals(
            """{"#":"${RootScope.CLASS_ID}:1","errorMessage":{"key":"error.unexpectedWithCause","args":{"cause":"connection refused"}},"errorSeq":1}""",
            rootScope(),
        )
    }

    @Test
    fun theSameErrorTwice_isCountedTwice_soTheClientShowsTwoToasts() {
        app.alertUnexpectedError(log, "Buying a product", IllegalStateException())
        app.alertUnexpectedError(log, "Buying a product", IllegalStateException())
        assertEquals(
            """{"#":"${RootScope.CLASS_ID}:1","errorMessage":{"key":"error.unexpected","args":{}},"errorSeq":2}""",
            rootScope(),
        )
    }

    @Test
    fun theBrowsersAlert_isNotUsedForIt() {
        app.alertUnexpectedError(log, "Buying a product", IllegalStateException())
        assertFalse("alertMessage" in write(app.remote.browser.scope, RemoteBrowserPresenter.BROWSER_VSID))
    }
}
