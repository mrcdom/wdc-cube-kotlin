package br.com.wdc.framework.commons.concurrent

import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

/** A count per key in a fixed window of a clock minute. */
class PerMinuteLimitTest {

    private class TestClock(var now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId) = this
        override fun instant() = now
    }

    private val clock = TestClock(Instant.parse("2026-12-28T12:00:15Z"))

    @Test
    fun aKeyPastTheLimit_waitsUntilTheMinuteTurns() {
        val limit = PerMinuteLimit({ 2 }, clock)
        assertEquals(0, limit.count("10.0.0.1"))
        assertEquals(0, limit.count("10.0.0.1"))
        assertEquals(45, limit.count("10.0.0.1"), "45 s left in the minute")
        assertEquals(0, limit.count("10.0.0.2"), "another key has its own count")

        clock.now = Instant.parse("2026-12-28T12:01:00Z")
        assertEquals(0, limit.count("10.0.0.1"), "a new minute counts again")
        assertEquals(1, limit.size, "the windows of the minute gone were let go of")
    }

    @Test
    fun noLimit_andNoKey_countNothing() {
        val off = PerMinuteLimit({ 0 }, clock)
        repeat(10) { assertEquals(0, off.count("10.0.0.1")) }
        val limit = PerMinuteLimit({ 1 }, clock)
        assertEquals(0, limit.count(null))
        assertEquals(0, limit.count(null))
        assertEquals(0, limit.size)
    }
}
