package br.com.wdc.framework.commons.concurrent

import java.time.Clock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Counts calls per key (a client's address) in a fixed window of a clock minute, and says when a key went past the
 * limit: for how many seconds it must wait, until the minute turns. The count is in this process's memory; the windows
 * of a minute gone are let go of on the first count of a new one.
 *
 * @param perMinute the limit, read on each count; `0` or less: no limit
 */
class PerMinuteLimit(private val perMinute: () -> Int, private val clock: Clock = Clock.systemUTC()) {

    private class Window(val minute: Long) {
        val count = AtomicLong()
    }

    private val windows = ConcurrentHashMap<String, Window>()

    /** The minute of the last cleanup. */
    private val cleaned = AtomicLong(Long.MIN_VALUE)

    /**
     * Counts a call of [key]: `0` when it is within the limit, or else the seconds until the minute turns (at least
     * 1). A `null` key, and any key while there is no limit, is not counted.
     */
    fun count(key: String?): Long {
        val limit = perMinute()
        if (key == null || limit <= 0) return 0
        val now = clock.millis()
        val minute = Math.floorDiv(now, MINUTE)
        val last = cleaned.get()
        if (last != minute && cleaned.compareAndSet(last, minute)) {
            windows.entries.removeIf { it.value.minute < minute }
        }
        val window = windows.compute(key) { _, current ->
            if (current == null || current.minute != minute) Window(minute) else current
        }!!
        if (window.count.incrementAndGet() <= limit) return 0
        val remaining = MINUTE - Math.floorMod(now, MINUTE)
        return (remaining + 999) / 1000
    }

    /** How many keys have a window now. */
    val size: Int get() = windows.size

    private companion object {
        const val MINUTE = 60_000L
    }
}
