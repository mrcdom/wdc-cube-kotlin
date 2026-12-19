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
 * Only over REST: a call inside the server (a remote view) has no address, and its sign-ins are held by the
 * per-account limit (`LoginThrottle`) alone. The count is per instance, in memory, and the address is the
 * connection's: behind a proxy, every client is the proxy's — the proxy's own limit is the one that sees them apart.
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
                Api.Error.TOO_MANY_REQUESTS, "Too many authentication requests",
                mapOf("seconds" to ((remaining + 999) / 1000).toString()),
            )
        }
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
