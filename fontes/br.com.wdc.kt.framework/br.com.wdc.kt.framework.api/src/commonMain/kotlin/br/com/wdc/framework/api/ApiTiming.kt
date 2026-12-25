package br.com.wdc.framework.api

import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds

/**
 * How long an action took: [server], what the server took to carry it out (`Server-Timing: action;dur=…`), and
 * [total], the call as a whole, measured by the caller. In the server's process both are measured there.
 */
data class ApiTiming(val server: Duration, val total: Duration) {

    companion object {
        /** No time: an answer that did not say. */
        val NONE = ApiTiming(Duration.ZERO, Duration.ZERO)

        /** The `Server-Timing` value of [server]: `action;dur=12.345`, in milliseconds to the nearest microsecond. */
        fun serverTimingOf(server: Duration): String {
            // rounded, as the total of the REST layer is: 1.9995 ms reads 2.000, not 1.999
            val micros = (server.inWholeNanoseconds.coerceIn(0, Long.MAX_VALUE - 500) + 500) / 1000
            return "action;dur=${micros / 1000}.${(micros % 1000).toString().padStart(3, '0')}"
        }

        /** The time of the `action` metric of a `Server-Timing` value; zero when it has none. */
        fun serverOf(header: String?): Duration {
            if (header.isNullOrBlank()) return Duration.ZERO
            for (metric in header.split(',')) {
                val parts = metric.split(';').map { it.trim() }
                if (parts.firstOrNull() != "action") continue
                val dur = parts.drop(1).firstOrNull { it.startsWith("dur=") }?.substringAfter("dur=")?.toDoubleOrNull()
                    ?: return Duration.ZERO
                return kotlin.math.round(dur * 1000).toLong().microseconds
            }
            return Duration.ZERO
        }
    }
}

/**
 * What an action's call answered: the [body], how long it took, and the answer's headers (by lower-case name). The
 * action makes its outcome of it ([ActionContract.outcome]), the same way in the process and over REST.
 */
class ApiReply<B>(val body: B, val timing: ApiTiming, headers: Map<String, String> = emptyMap()) {

    /** The headers, by lower-case name. */
    val headers: Map<String, String> = headers.mapKeys { it.key.lowercase() }

    /** The header [name], whatever its case. */
    fun header(name: String): String? = headers[name.lowercase()]
}
