package br.com.wdc.framework.commons.locale

import kotlinx.datetime.IllegalTimeZoneException
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext

/**
 * The language and the time zone of a client, as it tells them: a BCP 47 tag (`pt-BR`), or several in order of
 * preference as `Accept-Language` gives them (`pt-BR,pt;q=0.9,en;q=0.5`), and an IANA zone (`America/Sao_Paulo`) or an
 * offset (`-03:00`); either one `null` when it does not say. A value that is blank, or longer than [MAX_LENGTH], is
 * not told.
 *
 * Both are the client's input, for what it is shown — the language of a text, the day "today" is — and never for what
 * it may do.
 */
class ClientLocale(language: String?, timeZone: String?) {

    /** The language tag, or the tags in order of preference; `null` when not told. */
    val language: String? = clean(language)

    /** The time zone id; `null` when not told. */
    val timeZone: String? = clean(timeZone)

    fun withLanguage(language: String?): ClientLocale = ClientLocale(language, timeZone)

    fun withTimeZone(timeZone: String?): ClientLocale = ClientLocale(language, timeZone)

    /** The values of [other] where this one tells none. */
    fun or(other: ClientLocale): ClientLocale = ClientLocale(language ?: other.language, timeZone ?: other.timeZone)

    /** The time zone, or [fallback] when it tells none or one that is no zone. */
    fun zoneOr(fallback: TimeZone): TimeZone {
        val id = timeZone ?: return fallback
        return try {
            TimeZoneContext.System.get(id)
        } catch (notAZone: IllegalTimeZoneException) {
            fallback
        }
    }

    override fun equals(other: Any?): Boolean =
        other is ClientLocale && other.language == language && other.timeZone == timeZone

    override fun hashCode(): Int = 31 * (language?.hashCode() ?: 0) + (timeZone?.hashCode() ?: 0)

    override fun toString(): String = "ClientLocale(language=$language, timeZone=$timeZone)"

    companion object {
        /** A client that told nothing. */
        val UNKNOWN = ClientLocale(null, null)

        /** The longest language or zone taken: longer, it is not told. */
        const val MAX_LENGTH = 256

        private fun clean(value: String?): String? {
            val trimmed = value?.trim() ?: return null
            return if (trimmed.isEmpty() || trimmed.length > MAX_LENGTH) null else trimmed
        }
    }
}
