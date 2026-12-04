package br.com.wdc.framework.cube.todomvc.support

/**
 * Virtual time with timers: nothing moves until a test calls [advance], and the timers due meanwhile run in the
 * coroutine that called it, in the order they are due. A timer's task is suspending: it usually runs an action of
 * the application, which waits for its turn.
 */
class FakeClock {

    var now: Long = 0
        private set

    private val timers = ArrayList<Timer>()

    /** A timer that runs [task] every [periodMillis], the first time one period from now. */
    fun every(periodMillis: Long, task: suspend () -> Unit): Timer {
        val timer = Timer(now + periodMillis, periodMillis, task)
        timers += timer
        return timer
    }

    /** Moves the time forward, running each timer as it comes due. */
    suspend fun advance(millis: Long) {
        val target = now + millis
        while (true) {
            val next = timers.filter { it.isActive && it.due <= target }.minByOrNull { it.due }
            if (next == null) {
                now = target
                return
            }
            now = next.due
            next.due += next.period
            next.task()
        }
    }

    /** The timers not cancelled. */
    fun activeTimers(): Int {
        timers.removeAll { !it.isActive }
        return timers.size
    }

    class Timer internal constructor(
        internal var due: Long,
        internal val period: Long,
        internal val task: suspend () -> Unit,
    ) {

        var isActive: Boolean = true
            private set

        fun cancel() {
            isActive = false
        }
    }
}
