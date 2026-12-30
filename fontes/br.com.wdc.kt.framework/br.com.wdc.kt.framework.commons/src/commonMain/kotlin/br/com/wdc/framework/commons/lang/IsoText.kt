package br.com.wdc.framework.commons.lang

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/**
 * A day, a moment of a day and a time of day as the presentation writes them in an address, a form and a scope:
 * ISO 8601, one text for one value, so two texts of the same moment are equal. The seconds are always written, and a
 * fraction only when it is not zero, with no trailing zero:
 * - a day: `2026-12-29`;
 * - a moment of a day: `2026-12-29T09:30:00`, `2026-12-29T09:30:00.5`;
 * - a time of day: `09:30:00`.
 *
 * (`LocalTime.toString()` leaves the seconds out when they are zero: the same moment would go as `09:30` once and as
 * `09:30:00` another time, and a view that compares the text would see a change where there is none.)
 *
 * A text read may leave the seconds out (`2026-12-29T09:30`, `09:30`: what an `<input type="time">` gives). One that
 * is no real day or time (`2026-02-30`, `24:00`), or is written another way (`29/12/2026`, `9:30`, a sign or a fifth
 * digit in the year), reads as `null`. The rule is the same in the generated TypeScript contract (`IsoDate.of`).
 */
object IsoText {

    private val DAY = Regex("""(\d{4})-(\d{2})-(\d{2})""")

    private val TIME = Regex("""(\d{2}):(\d{2})(?::(\d{2})(?:\.(\d{1,9}))?)?""")

    /** `2026-12-29`; `null` for `null`. */
    fun of(day: LocalDate?): String? = day?.let(::dayText)

    /** `2026-12-29T09:30:00`; `null` for `null`. */
    fun of(moment: LocalDateTime?): String? = moment?.let { "${dayText(it.date)}T${timeText(it.time)}" }

    /** `09:30:00`; `null` for `null`. */
    fun of(time: LocalTime?): String? = time?.let(::timeText)

    /** The day [text] names; `null` for none, `""` or a text that is no real day. */
    fun date(text: String?): LocalDate? {
        val match = text?.let(DAY::matchEntire) ?: return null
        val (year, month, day) = match.destructured
        return try {
            LocalDate(year.toInt(), month.toInt(), day.toInt())
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /** The moment [text] names, its seconds optional; `null` for none, `""` or a text that is no moment. */
    fun dateTime(text: String?): LocalDateTime? {
        val at = text?.indexOf('T') ?: return null
        if (at < 0) return null
        val day = date(text.substring(0, at)) ?: return null
        val time = time(text.substring(at + 1)) ?: return null
        return LocalDateTime(day, time)
    }

    /** The time [text] names, its seconds optional; `null` for none, `""` or a text that is no time. */
    fun time(text: String?): LocalTime? {
        val match = text?.let(TIME::matchEntire) ?: return null
        val (hour, minute, second, fraction) = match.destructured
        return try {
            LocalTime(hour.toInt(), minute.toInt(), second.ifEmpty { "0" }.toInt(), fraction.padEnd(9, '0').toInt())
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun dayText(day: LocalDate): String =
        "${pad(day.year, 4)}-${pad(day.month.ordinal + 1, 2)}-${pad(day.day, 2)}"

    private fun timeText(time: LocalTime): String {
        val base = "${pad(time.hour, 2)}:${pad(time.minute, 2)}:${pad(time.second, 2)}"
        if (time.nanosecond == 0) return base
        return base + "." + pad(time.nanosecond, 9).trimEnd('0')
    }

    private fun pad(value: Int, digits: Int): String {
        // a year outside 0..9999 keeps its sign and its digits: no text of this format reads it back
        if (value < 0) return "-" + pad(-value, digits)
        return value.toString().padStart(digits, '0')
    }
}
