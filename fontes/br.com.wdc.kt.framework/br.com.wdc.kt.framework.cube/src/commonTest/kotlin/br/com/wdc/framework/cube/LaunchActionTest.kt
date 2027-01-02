package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.log.Log
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

/** An action asked from outside a coroutine: a timer, a listener, a notice from another server. */
class LaunchActionTest {

    /** An application whose presenters have a scope of their own, which its release does not cancel. */
    private class App(scope: CoroutineScope? = null) : CubeApplication(emptyList()) {
        override val launchScope: CoroutineScope = scope ?: super.launchScope

        val alerts = ArrayList<String>()

        override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
            alerts += "$message: ${e.message}"
        }
    }

    @Test
    fun itWaitsForTheActionInProgress() = runTest {
        val app = App()
        val order = ArrayList<String>()
        val gate = CompletableDeferred<Unit>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            app.runAction {
                gate.await()
                order += "first"
            }
        }
        val launched = app.launchAction { order += "launched" }
        gate.complete(Unit)
        first.join()
        launched.join()
        assertEquals(listOf("first", "launched"), order)
    }

    @Test
    fun whatItFailsWith_anErrorToo_isToldToTheApplication_andTheNextOneRuns() = runTest {
        val app = App()
        app.launchAction { throw NotImplementedError("not there yet") }.join()
        var ran = false
        app.launchNavigation { ran = true }.join()
        assertEquals(listOf("Launched action failed: not there yet"), app.alerts)
        assertTrue(ran)
    }

    @Test
    fun whatWaitsForItsTurnAsTheApplicationIsReleased_doesNotRun() = runTest {
        val app = App(this)
        val gate = CompletableDeferred<Unit>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) { app.runAction { gate.await() } }
        var ran = false
        val launched = app.launchAction { ran = true }
        testScheduler.runCurrent()
        app.release()
        gate.complete(Unit)
        first.join()
        launched.join()
        assertFalse(ran)
    }

    @Test
    fun onceTheApplicationIsReleased_nothingRuns() = runTest {
        val app = App()
        app.release()
        var ran = false
        app.launchAction { ran = true }.join()
        assertFalse(ran)
    }
}
