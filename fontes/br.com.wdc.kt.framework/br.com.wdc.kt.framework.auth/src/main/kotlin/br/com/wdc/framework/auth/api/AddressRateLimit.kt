package br.com.wdc.framework.auth.api

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.commons.concurrent.PerMinuteLimit
import java.time.Clock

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
internal class AddressRateLimit(perMinute: () -> Int, clock: Clock = Clock.systemUTC()) {

    private val limit = PerMinuteLimit(perMinute, clock)

    /** Counts a call from [address]; nothing without one. Above the limit, `api.TOO_MANY_REQUESTS`. */
    fun check(address: String?) {
        val seconds = limit.count(address)
        if (seconds > 0) {
            throw ApiException(Api.Error.TOO_MANY_REQUESTS, params = mapOf("seconds" to seconds.toString()))
        }
    }
}
