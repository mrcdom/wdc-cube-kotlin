package br.com.wdc.store.api.impl.session

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Limits the sign-in actions (challenge, sign-in, resume, renewal) per client address and minute: they are public —
 * no token yet —, so a password guessed by brute force comes through them. A fixed window per clock minute; above
 * the limit, `api.TOO_MANY_REQUESTS` with the `seconds` to wait (and `Retry-After` over REST).
 *
 * Over REST and from a remote view alike: a call inside the server counts against the address of the view's client
 * (its socket's, the last one's after a close), and one with no address (no socket ever attached, an application with no client elsewhere) is held by
 * the per-account limit (`LoginThrottle`) alone. The count is per instance, in memory. The address is the client's:
 * behind a trusted proxy (`server.trustedProxies`) the one it tells, otherwise the connection's.
 *
 * @param perMinute read at each call (`0` or less = no limit)
 */
internal class AddressRateLimit(private val perMinute: () -> Int, private val clock: Clock = Clock.systemUTC()) {

    private class Window(val minute: Long) {
        val count = AtomicLong()
    }

    private val windows = ConcurrentHashMap<String, Window>()
    private val cleaned = AtomicLong(Long.MIN_VALUE)

    /** Counts a call from [address]; nothing without one. Above the limit, `api.TOO_MANY_REQUESTS`. */
    fun check(address: String?) {
        val limit = perMinute()
        if (address == null || limit <= 0) return
        val now = clock.millis()
        val minute = Math.floorDiv(now, MINUTE)
        val last = cleaned.get()
        if (last != minute && cleaned.compareAndSet(last, minute)) {
            windows.entries.removeIf { it.value.minute < minute }
        }
        val window = windows.compute(address) { _, current ->
            if (current == null || current.minute != minute) Window(minute) else current
        }!!
        if (window.count.incrementAndGet() > limit) {
            val remaining = MINUTE - Math.floorMod(now, MINUTE)
            throw ApiException(
                Api.Error.TOO_MANY_REQUESTS,
                params = mapOf("seconds" to ((remaining + 999) / 1000).toString()),
            )
        }
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
