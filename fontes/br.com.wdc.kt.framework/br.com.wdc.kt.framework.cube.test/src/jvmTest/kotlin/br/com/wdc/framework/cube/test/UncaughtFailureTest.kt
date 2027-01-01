package br.com.wdc.framework.cube.test

import br.com.wdc.framework.cube.test.TestHostTest.Companion.noteAddress
import br.com.wdc.framework.cube.test.TestHostTest.NotesApp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

/**
 * A failure off the turn that no action is there to throw: `runTest` reports it, so the test does not pass unaware.
 * On the JVM, where a test can look at how another `runTest` ended.
 */
class UncaughtFailureTest {

    /** How a test with [body] as its whole body ends. */
    private fun failureOf(body: suspend TestScope.() -> Unit): AssertionError =
        assertFailsWith<AssertionError> { runTest(testBody = body) }

    private suspend fun started(): NotesApp {
        val app = NotesApp()
        app.host.startAt(noteAddress(3))
        // shown by the root, as a screen's content
        app.notes!!.scope.content = app.note!!.scope
        return app
    }

    @Test
    fun anAnswerThatComesAfterTheAction_andCannotBeShown_failsTheTest() {
        val failure = failureOf {
            val app = started()
            app.note!!.onLoadBehindAGate()
            app.note!!.gate.complete(Unit)
        }

        assertEquals(CANNOT_BE_SHOWN, failure.message)
    }

    @Test
    fun anAnswerThatComesWhileAnActionWaitsForAnotherThatNeverComes_failsTheTest() {
        val failure = failureOf {
            val app = started()
            app.note!!.onLoadBehindAGate()
            backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { app.note!!.onAsk() }
            app.note!!.gate.complete(Unit)
        }

        assertEquals(CANNOT_BE_SHOWN, failure.message)
    }

    @Test
    fun aCallThatFailsLater_withNoAction_failsTheTest() {
        val failure = failureOf {
            val app = NotesApp()
            val gate = CompletableDeferred<Unit>()
            app.host.startOffTurn {
                gate.await()
                throw AssertionError("the call broke later")
            }
            gate.complete(Unit)
        }

        assertEquals("the call broke later", failure.message)
    }

    private companion object {
        const val CANNOT_BE_SHOWN = "A remote client could not be shown this screen: NoteScope.extra cannot be written: " +
            "it holds a NotePresenter, which is no data"
    }
}
