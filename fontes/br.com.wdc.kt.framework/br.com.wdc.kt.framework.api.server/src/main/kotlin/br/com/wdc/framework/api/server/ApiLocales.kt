package br.com.wdc.framework.api.server

import br.com.wdc.framework.commons.locale.ClientLocale
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlin.time.Clock

/**
 * The languages the server answers in and its defaults: what makes, of the language and time zone a client tells
 * (`Accept-Language` and [br.com.wdc.framework.api.Api.TIME_ZONE_HEADER] over REST, the application's locale in the
 * same process), those an action is run with ([ApiContext.locale]).
 *
 * - The language is the first of the client's, in order of preference (`q`), that the server answers in — the same
 *   tag, or else one of the same language (`pt` or `pt-PT` is `pt-BR`) —, or else the first the server lists, its
 *   default. A server that lists none takes the client's first tag as it is.
 * - The time zone is the client's when it is one, or else the server's.
 *
 * The values are the client's input, for what the action shows: never for what it may do.
 */
class ApiLocales private constructor(
    /** The languages the server answers in, the default first; empty for a server that takes the client's. */
    val languages: List<String>,
    private val defaultLanguage: String,
    /** The time zone of a client that tells none, or one that is no zone. */
    val defaultZone: TimeZone,
    /** The clock of "now"; each call reads it in the call's zone. */
    val clock: Clock,
) {

    /** The time zone of a client that tells none, or one that is no zone. */
    fun withTimeZone(zone: TimeZone): ApiLocales = ApiLocales(languages, defaultLanguage, zone, clock)

    /** The clock of "now" (a fixed one in a test). */
    fun withClock(clock: Clock): ApiLocales = ApiLocales(languages, defaultLanguage, defaultZone, clock)

    /** What an action is run with, of what the client told: a language and a zone, always both. */
    fun resolve(told: ClientLocale): ClientLocale =
        ClientLocale(languageOf(told.language), told.zoneOr(defaultZone).id)

    private fun languageOf(told: String?): String {
        val wanted = parseAcceptLanguage(told)
        if (languages.isEmpty()) return wanted.firstOrNull() ?: defaultLanguage
        for (tag in wanted) {
            languages.firstOrNull { it.equals(tag, ignoreCase = true) }?.let { return it }
            val base = baseOf(tag)
            languages.firstOrNull { baseOf(it) == base }?.let { return it }
        }
        return defaultLanguage
    }

    companion object {
        /** Languages as the client tells them, `en-US` when it tells none; the system's zone and clock. */
        val DEFAULT = ApiLocales(emptyList(), "en-US", TimeZoneContext.System.currentTimeZone(), Clock.System)

        private val TAG = Regex("[A-Za-z]{1,8}(-[A-Za-z0-9]{1,8})*")

        /** The languages the server answers in, the default first. */
        fun of(defaultLanguage: String, vararg others: String): ApiLocales {
            val all = mutableListOf(defaultLanguage)
            others.forEach { other -> if (all.none { it.equals(other, ignoreCase = true) }) all += other }
            return ApiLocales(all, defaultLanguage, DEFAULT.defaultZone, DEFAULT.clock)
        }

        /**
         * The tags of an `Accept-Language` value, most preferred first: by `q` (1 when absent), in the order given
         * when equal. A tag with `q=0`, `*`, or one that is no tag is left out; `null` is none.
         */
        fun parseAcceptLanguage(header: String?): List<String> {
            if (header.isNullOrBlank()) return emptyList()
            class Ranked(val tag: String, val q: Double, val order: Int)
            val ranked = header.split(',').mapIndexedNotNull { order, item ->
                val parts = item.split(';')
                val tag = parts[0].trim()
                if (tag == "*" || !TAG.matches(tag)) return@mapIndexedNotNull null
                var q = 1.0
                parts.drop(1).map { it.trim() }.filter { it.startsWith("q=") }.forEach {
                    q = it.substring(2).trim().toDoubleOrNull() ?: 0.0
                }
                if (q > 0 && q <= 1) Ranked(tag, q, order) else null
            }
            return ranked.sortedWith(compareBy<Ranked> { -it.q }.thenBy { it.order }).map { it.tag }
        }

        private fun baseOf(tag: String): String = tag.substringBefore('-').lowercase()
    }
}
