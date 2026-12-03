package br.com.wdc.store.test.presentation

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.store.test.mock.RootPresenterMock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * An unexpected error is a passing notice over the screen, one per error: the root counts them ([RootScope.errorSeq]),
 * and each view shows a toast when the count changes — the same message twice is two toasts. The screen stays as it
 * was: the action failed and nothing changed.
 */
class UnexpectedErrorTest {

    private val app = RootPresenterMock()
    private val log = Log.getLogger("UnexpectedErrorTest")

    @AfterTest
    fun release() = app.release()

    @Test
    fun theSameErrorTwice_isCountedTwice() {
        val content = app.scope.content
        assertEquals(0, app.scope.errorSeq)

        app.alertUnexpectedError(log, "Opening a product", IllegalStateException("connection refused"))
        app.alertUnexpectedError(log, "Opening a product", IllegalStateException("connection refused"))

        assertEquals(2, app.scope.errorSeq)
        assertEquals("error.unexpectedWithCause", assertNotNull(app.scope.errorMessage).key)
        // nothing else of the root changed: the screen is where it was
        assertEquals(content, app.scope.content)
    }
}
