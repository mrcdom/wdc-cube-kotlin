package br.com.wdc.store.api.impl.session

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The per-address limit of the sign-in actions: a fixed window per clock minute, and the wait it names. */
class AddressRateLimitTest {

    private class TestClock(var now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId) = this
        override fun instant() = now
    }

    private val clock = TestClock(Instant.parse("2026-11-26T12:00:15Z"))

    @Test
    fun aboveTheLimit_waitsForTheMinuteToTurn() {
        val limit = AddressRateLimit({ 3 }, clock)
        repeat(3) { limit.check("10.0.0.1") }
        val refused = assertFailsWith<ApiException> { limit.check("10.0.0.1") }
        assertEquals(Api.Error.TOO_MANY_REQUESTS, refused.error)
        assertEquals("45", refused.params["seconds"], "the seconds left to the turn of the minute")

        // another address has its own count
        limit.check("10.0.0.2")

        // at the turn of the minute, the address counts from zero again
        clock.now = clock.now.plus(Duration.ofSeconds(45))
        repeat(3) { limit.check("10.0.0.1") }
        assertFailsWith<ApiException> { limit.check("10.0.0.1") }
    }

    @Test
    fun theWait_isRoundedUpToTheSecond() {
        clock.now = Instant.parse("2026-11-26T12:00:59.001Z")
        val limit = AddressRateLimit({ 1 }, clock)
        limit.check("10.0.0.1")
        assertEquals("1", assertFailsWith<ApiException> { limit.check("10.0.0.1") }.params["seconds"])
    }

    @Test
    fun zeroIsNoLimit() {
        val limit = AddressRateLimit({ 0 }, clock)
        repeat(1000) { limit.check("10.0.0.1") }
    }

    @Test
    fun aCallWithNoAddress_isNotCounted() {
        val limit = AddressRateLimit({ 1 }, clock)
        repeat(10) { limit.check(null) }
    }
}
