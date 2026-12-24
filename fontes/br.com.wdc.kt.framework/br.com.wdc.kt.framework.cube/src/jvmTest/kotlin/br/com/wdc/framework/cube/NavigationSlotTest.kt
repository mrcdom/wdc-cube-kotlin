package br.com.wdc.framework.cube

import java.util.concurrent.CyclicBarrier
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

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
}
