package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.function.Registration
import br.com.wdc.framework.commons.util.Defer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.time.Duration

/** The start of the registry's background work: undone when it fails halfway, once at a time, each stopping itself. */
class RemoteApplicationRegistryTest {

    private val registry = RemoteApplicationRegistry(TEST_SECURITY) { _, _ -> error("no session is made here") }

    /**
     * Keeps what is scheduled on it, never runs it; the [failAt]-th periodic schedule fails. The registry's tests start
     * it with one, and run its work themselves.
     */
    internal class CountingScheduler : ScheduledExecutor {
        val live = ArrayList<String>()
        var failAt = 0
        var periodic = 0

        private fun keep(name: String): Registration {
            live += name
            return Registration { live -= name }
        }

        override fun execute(command: () -> Unit): Registration = keep("once")

        override fun schedule(command: () -> Unit, delay: Duration): Registration = keep("delayed")

        override fun scheduleAtFixedRate(command: () -> Unit, initialDelay: Duration, period: Duration): Registration {
            if (++periodic == failAt) throw IllegalStateException("the scheduler is full")
            return keep("periodic-$periodic")
        }

        override fun scheduleWithFixedDelay(command: () -> Unit, initialDelay: Duration, delay: Duration): Registration =
            keep("delayed-periodic")
    }

    @Test
    fun aStartThatFailsHalfway_undoesWhatItScheduled_andCanStartAgain() {
        val scheduler = CountingScheduler()
        scheduler.failAt = 2
        val cleanUp = Defer()

        val failure = assertFailsWith<IllegalStateException> { registry.init(scheduler, cleanUp) }

        assertEquals("the scheduler is full", failure.message)
        assertEquals(listOf(), scheduler.live, "the first schedule is taken back")
        assertFailsWith<IllegalStateException>("not started") { registry.scheduler() }

        registry.init(scheduler, cleanUp)
        assertSame(scheduler, registry.scheduler())
        assertEquals(2, scheduler.live.size)
        cleanUp.run()
        assertEquals(listOf(), scheduler.live)
    }

    @Test
    fun theCleanUpOfAnEarlierStart_runLate_leavesALaterOneRunning() {
        val scheduler = CountingScheduler()
        val first = Defer()
        registry.init(scheduler, first)
        first.run()
        val second = Defer()
        registry.init(scheduler, second)

        first.run() // the earlier start's clean-up, run again late

        assertSame(scheduler, registry.scheduler(), "still started")
        assertEquals(listOf("periodic-3", "periodic-4"), scheduler.live, "the later start's two tasks")
        second.run()
        assertEquals(listOf(), scheduler.live)
    }

    @Test
    fun aSecondStart_whileStarted_isRefused() {
        val scheduler = CountingScheduler()
        val cleanUp = Defer()
        registry.init(scheduler, cleanUp)

        assertFailsWith<IllegalStateException> { registry.init(scheduler, Defer()) }

        assertEquals(2, scheduler.live.size, "only the first start's two tasks")
        cleanUp.run()
    }
}
