package br.com.wdc.framework.commons.concurrent

import java.util.concurrent.CountDownLatch
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

class ThreadScheduledExecutorTest {

    @Test
    fun aCancelledTask_leavesTheQueueAtOnce() {
        val pool = ScheduledThreadPoolExecutor(1)
        ThreadScheduledExecutor(pool).use { scheduler ->
            val registration = scheduler.schedule({}, 1.hours)
            assertEquals(1, pool.queue.size)

            registration.remove()

            // not kept, with what it holds, until its hour comes
            assertEquals(0, pool.queue.size)
        }
    }

    @Test
    fun aTaskRunsOnAVirtualThread_namedAfterTheScheduler() {
        ThreadScheduledExecutor.ofVirtualThreads("background").use { scheduler ->
            val ran = CountDownLatch(1)
            var thread: Thread? = null
            scheduler.execute {
                thread = Thread.currentThread()
                ran.countDown()
            }

            assertTrue(ran.await(5, TimeUnit.SECONDS))
            assertTrue(thread!!.isVirtual)
            assertTrue(thread!!.name.startsWith("background-"), thread!!.name)
        }
    }

    @Test
    fun aSlowTask_doesNotHoldUpAPeriodicOne() {
        ThreadScheduledExecutor.ofVirtualThreads("slow").use { scheduler ->
            val slowStarted = CountDownLatch(1)
            val release = CountDownLatch(1)
            scheduler.execute {
                slowStarted.countDown()
                release.await()
            }
            assertTrue(slowStarted.await(5, TimeUnit.SECONDS))

            val ticks = CountDownLatch(3)
            val registration = scheduler.scheduleAtFixedRate({ ticks.countDown() }, 10.milliseconds, 10.milliseconds)

            assertTrue(ticks.await(5, TimeUnit.SECONDS), "the periodic task ran while the slow one waited")
            registration.remove()
            release.countDown()
        }
    }

    @Test
    fun removingARegistration_cancelsItsTask() {
        ThreadScheduledExecutor.ofVirtualThreads("cancel").use { scheduler ->
            val runs = AtomicInteger()
            val registration = scheduler.scheduleAtFixedRate({ runs.incrementAndGet() }, 10.milliseconds, 10.milliseconds)
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (runs.get() == 0 && System.nanoTime() < deadline) Thread.sleep(5)

            registration.remove()
            Thread.sleep(50)
            val afterRemove = runs.get()
            Thread.sleep(100)

            assertEquals(afterRemove, runs.get(), "no run after the registration was removed")
        }
    }

    @Test
    fun close_stopsWhatIsScheduled() {
        val scheduler = ThreadScheduledExecutor.ofVirtualThreads("close")
        val runs = AtomicInteger()
        scheduler.schedule({ runs.incrementAndGet() }, 200.milliseconds)

        scheduler.close()
        Thread.sleep(400)

        assertEquals(0, runs.get())
    }
}
