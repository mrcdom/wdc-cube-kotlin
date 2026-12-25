package br.com.wdc.framework.cube

import java.util.concurrent.CyclicBarrier
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

/** A call started while the application is released counts before the release, or not at all. */
class DeliveryReleaseTest {

    private class App : CubeApplication(listOf(ROOT)) {
        @Volatile
        var released = false

        @Volatile
        var delivering: Thread? = null
        val settledAfterTheRelease = AtomicInteger()

        // a call that runs settles on its own thread, maybe as the release returns: only one started after the
        // release would settle on the thread that asked for it
        override fun deliveriesSettled() {
            if (released && Thread.currentThread() === delivering) settledAfterTheRelease.incrementAndGet()
        }
    }

    private companion object {
        val ROOT = CubeTreePlace.root("delivery-release") { app: App -> TestRoot(app, EmptyScope()) { _, _, _ -> true } }
    }

    @Test
    fun aCallStartedAsTheApplicationIsReleased_neverSettlesAfterTheRelease() {
        repeat(3000) { round ->
            val app = App()
            val barrier = CyclicBarrier(2)
            val releasing = Thread {
                barrier.await()
                app.release()
                app.released = true
            }
            val delivering = Thread {
                app.delivering = Thread.currentThread()
                barrier.await()
                repeat(20) { app.deliver(call = { 1 }, answer = { _, _ -> }) }
            }
            releasing.start()
            delivering.start()
            releasing.join()
            delivering.join()
            assertEquals(0, app.settledAfterTheRelease.get(), "round $round: a call started after the release counted, then settled")
        }
    }
}
