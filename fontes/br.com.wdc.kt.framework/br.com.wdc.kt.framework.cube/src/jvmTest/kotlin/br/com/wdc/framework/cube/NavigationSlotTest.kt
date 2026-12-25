package br.com.wdc.framework.cube

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The navigation slot is taken by one navigation at a time, whichever threads ask for it at once. */
class NavigationSlotTest {

    private class App : CubeApplication(listOf(ROOT))

    private companion object {
        val ROOT = CubeTreePlace.root("slot") { app: App -> TestRoot(app, EmptyScope()) { _, _, _ -> true } }
    }

    @Test
    fun manyThreadsAskingAtOnce_oneTakesTheSlot() {
        val app = App()
        val threads = 8
        repeat(300) { round ->
            val barrier = CyclicBarrier(threads)
            val taken = AtomicInteger()
            val workers = (1..threads).map {
                Thread {
                    val navigation = app.navigate<App>()
                    barrier.await()
                    if (app.takeSlotIfFree(navigation)) taken.incrementAndGet()
                }
            }
            workers.forEach { it.start() }
            workers.forEach { it.join() }
            assertEquals(1, taken.get(), "round $round")
            app.endNavigation(success = true)
        }
    }

    @Test
    fun theEndOfAProbesTrial_wakesNoOne_theNavigationThatFollowsItDoes() = runTest {
        val app = App()
        assertTrue(app.takeSlotIfFree(app.navigate<App>()))
        var took: Boolean? = null
        launch { took = app.waitForSlot(app.navigate<App>()) }
        testScheduler.runCurrent()

        app.endNavigation(success = false, trial = true)
        testScheduler.runCurrent()
        assertNull(took, "a trial's end is no end: the request still waits")

        assertTrue(app.takeSlotIfFree(app.navigate<App>()), "the navigation that follows the trial takes the slot first")
        app.endNavigation(success = true)
        testScheduler.runCurrent()
        assertEquals(true, took)
    }

    @Test
    fun aTrialWhoseNavigationWillNotFollow_letsWhoeverWaitsGiveUp() = runTest {
        val app = App()
        assertTrue(app.takeSlotIfFree(app.navigate<App>()))
        var took: Boolean? = null
        launch { took = app.waitForSlot(app.navigate<App>()) }
        testScheduler.runCurrent()

        app.endNavigation(success = false, trial = true)
        app.abandonTrial()
        testScheduler.runCurrent()
        assertEquals(false, took, "no navigation follows: the request gives up instead of waiting for ever")
    }
}
