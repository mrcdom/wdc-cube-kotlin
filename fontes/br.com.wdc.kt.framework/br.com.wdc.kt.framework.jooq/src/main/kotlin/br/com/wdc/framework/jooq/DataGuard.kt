package br.com.wdc.framework.jooq

import br.com.wdc.framework.domain.exception.ConstraintViolationException
import br.com.wdc.framework.domain.exception.InvalidRequestException
import java.math.BigDecimal
import java.sql.SQLException
import org.jooq.DSLContext
import org.jooq.DataType
import org.jooq.ExecuteContext
import org.jooq.ExecuteListener
import org.jooq.Field
import org.jooq.Query
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.OffsetTime
import java.time.temporal.ChronoUnit
import java.time.ZoneOffset
import kotlin.time.Instant

/**
 * What every statement of a repository goes through, whoever calls it — a presenter in the server or the REST API.
 * Install it on the `DSLContext` (`DefaultConfiguration().set(DataGuard())`):
 *
 * - a value no column can hold is refused before the statement runs ([InvalidRequestException]): text with half of a
 *   surrogate pair, which a database may store and then fail to read back (H2 does: every listing of the table fails
 *   with it), a NaN or infinite number, and a day or a moment outside the years 1 to 9999, which no reader of the row
 *   could parse back;
 * - a moment or a time of day (`LocalDateTime`, `OffsetDateTime`, `Instant`, `LocalTime`, `OffsetTime`) is cut at the
 *   microsecond before the statement is written (PostgreSQL keeps no more, and H2 is given no more): the database
 *   would round it, and round `9999-12-31T23:59:59.9999999` into the year 10000 and `23:59:59.9999999` into `24:00:00`. The statement binds the
 *   value cut, so it reads back as it was written. The values of a batch are checked, not cut. The guard cuts no
 *   value at the digits of a column that keeps fewer (`TIMESTAMP(0)`): a value compared with the column must stay
 *   whole, or `AT >= 10:00:00.5` would become `AT >= 10:00:00` and find the row of 10:00:00. A value written to such
 *   a column is cut at its digits where the write is made: [ChangedColumns] and [JsonQuery.insert] do it, and a write
 *   made by hand passes its value through [cut] with the column;
 * - a change the data refuses (SQLState class 23: a reference to a row that does not exist, a required field without a
 *   value, a value already taken) becomes a [ConstraintViolationException]: the request is wrong, not the server.
 */
class DataGuard : ExecuteListener {

    override fun renderStart(ctx: ExecuteContext) {
        ctx.query()?.let(::cut)
    }

    override fun executeStart(ctx: ExecuteContext) {
        check(ctx.query())
        ctx.batchQueries()?.forEach(::check)
    }

    override fun exception(ctx: ExecuteContext) {
        ctx.sqlException()?.let(::violationOf)?.let(ctx::exception)
    }

    companion object {
        /** The [BigDecimal] of [value]; a NaN or infinite number is the request's fault, not a raw `NumberFormatException`. */
        fun decimal(value: Double): BigDecimal {
            if (!value.isFinite()) throw InvalidRequestException("A number must be finite: $value")
            return BigDecimal.valueOf(value)
        }

        /**
         * The UTC date-time of [instant], for a `TIMESTAMP` column without time zone: to the microsecond, **cut**, not
         * rounded — the database would round `23:59:59.999999999` of the last day of year 9999 up into year 10000,
         * which no reader of the row parses back: the row would fail every read of its table. An instant outside years
         * 1 to 9999 is the request's fault. A column that keeps fewer digits cuts it at them where the write is made
         * ([cut] with the column).
         */
        fun timestamp(instant: Instant): LocalDateTime {
            val dateTime = try {
                LocalDateTime.ofEpochSecond(instant.epochSeconds, instant.nanosecondsOfSecond / 1_000 * 1_000, ZoneOffset.UTC)
            } catch (e: DateTimeException) {
                throw InvalidRequestException("A date is out of the years 1 to 9999: $instant")
            }
            if (dateTime.year !in 1..9999) throw InvalidRequestException("A date is out of the years 1 to 9999: $instant")
            return dateTime
        }

        /**
         * [dateTime] for a `TIMESTAMP` column, as it is: to the microsecond, **cut**, not rounded (the database would
         * round `9999-12-31T23:59:59.999999999` up into year 10000, which no reader of the row parses back). A
         * date-time outside years 1 to 9999 is the request's fault. A column that keeps fewer digits cuts it at them
         * where the write is made ([cut] with the column).
         */
        fun timestamp(dateTime: LocalDateTime): LocalDateTime {
            requireYears(dateTime)
            return dateTime.truncatedTo(ChronoUnit.MICROS)
        }

        /**
         * [time] for a `TIME` column: to the microsecond, **cut** (the database would round `23:59:59.9999999` up to
         * `24:00:00`, which is no `LocalTime`). A column that keeps fewer digits (`TIME(3)`) cuts it at them where the
         * write is made ([cut] with the column).
         */
        fun time(time: LocalTime): LocalTime = time.truncatedTo(ChronoUnit.MICROS)

        /** Whether [dsl] has a data guard: a statement run past jOOQ (straight JDBC) then applies it by hand. */
        fun isOn(dsl: DSLContext): Boolean =
            dsl.configuration().executeListenerProviders().any { it.provide() is DataGuard }

        /** Runs [block], a JDBC call; with [guarded], what the request got wrong comes out as [violationOf] names it. */
        inline fun <T> translating(guarded: Boolean, block: () -> T): T =
            try {
                block()
            } catch (e: SQLException) {
                if (!guarded) throw e
                throw violationOf(e) ?: e
            }

        /**
         * What [e] says of the request, when the request is at fault; otherwise `null`:
         * - a change the data refuses (SQLState class 23) is a [ConstraintViolationException];
         * - a value the column cannot hold — text too long (22001), a number out of its range (22003), a character
         *   the database does not store (22021, PostgreSQL's NUL) —, or a `LIKE` pattern that ends with its escape
         *   character (22025), is an [InvalidRequestException].
         */
        fun violationOf(e: SQLException): InvalidRequestException? {
            val state = e.sqlState ?: return null
            return when {
                state == "22001" -> InvalidRequestException("A text is longer than its field holds")
                state == "22003" -> InvalidRequestException("A number is out of the range its field holds")
                state == "22021" -> InvalidRequestException("A text has a character the database does not store")
                state == "22025" -> InvalidRequestException("A search pattern ends with an escape that escapes nothing")
                state == "23502" -> ConstraintViolationException("A required field has no value")
                state == "23503" || state == "23506" ->
                    ConstraintViolationException("A reference to a row that does not exist, or a row that is still referenced")
                state == "23505" -> ConstraintViolationException("A value that is already taken")
                state.startsWith("23") -> ConstraintViolationException("The data refuses the change")
                else -> null
            }
        }

        /** Refuses a bind value of [query] no column can hold. */
        fun check(query: Query?) {
            query ?: return
            for (value in query.bindValues) {
                if (value is String && !wellFormed(value)) {
                    throw InvalidRequestException("Text with half of a surrogate pair is no Unicode text")
                }
                if (value is Double && !value.isFinite() || value is Float && !value.isFinite()) {
                    throw InvalidRequestException("A number must be finite: $value")
                }
                requireYears(value)
            }
        }

        /**
         * [value] as [column] keeps it: a moment or a time of day cut at the fractional digits of a second its data type
         * declares (`TIMESTAMP(0)`: the second; `TIME(3)`: the millisecond; the microsecond when it declares none, and
         * at most), never rounded; any other value as it is.
         *
         * For a value written to the column. The writes the framework makes ([ChangedColumns], [JsonQuery.insert]) cut
         * their values so; a write made by hand with jOOQ to a column that keeps fewer than six digits passes its value
         * through it (`.set(VISIT.ARRIVED, DataGuard.cut(at, VISIT.ARRIVED))`), or the database rounds it, and rounds
         * `23:59:59.7` in a `TIMESTAMP(0)` into the next day. Never for a value compared with the column: the database
         * compares the column with the whole value, and cut, the value would find a row it should not.
         */
        @Suppress("UNCHECKED_CAST")
        fun <V> cut(value: V, column: Field<*>): V = cut(value, digitsOf(column.dataType)) as V

        /**
         * Binds to [query], in place of each moment and time of day it binds, the value cut at the microsecond; what
         * [renderStart] does before jOOQ writes a statement, and a statement run past jOOQ (straight JDBC) does by hand.
         */
        internal fun cut(query: Query) {
            val params = query.params.values.toList()
            for ((i, param) in params.withIndex()) {
                val value = param.value
                val cut = cut(value)
                if (cut != value) query.bind(i + 1, cut)
            }
        }

        /** The microsecond: the most of a second the guard keeps, and what it cuts every bound value at. */
        internal const val MICROSECOND_DIGITS = 6

        /** The fractional digits of a second that [type] keeps: those it declares, at most six; else six. */
        internal fun digitsOf(type: DataType<*>?): Int =
            if (type == null || !type.precisionDefined()) MICROSECOND_DIGITS
            else type.precision().coerceIn(0, MICROSECOND_DIGITS)

        /**
         * A moment or a time of day cut at [digits] fractional digits of a second (0 to 6), never rounded; any other
         * value as it is.
         */
        internal fun cut(value: Any?, digits: Int = MICROSECOND_DIGITS): Any? {
            val step = STEP_NANOS[digits]
            return when (value) {
                is LocalDateTime -> value.minusNanos((value.nano % step).toLong())
                is OffsetDateTime -> value.minusNanos((value.nano % step).toLong())
                is java.time.Instant -> value.minusNanos((value.nano % step).toLong())
                is LocalTime -> value.minusNanos((value.nano % step).toLong())
                is OffsetTime -> value.minusNanos((value.nano % step).toLong())
                else -> value
            }
        }

        /** The nanoseconds of the last fractional digit kept, by the digits kept. */
        private val STEP_NANOS = intArrayOf(1_000_000_000, 100_000_000, 10_000_000, 1_000_000, 100_000, 10_000, 1_000)

        private val FIRST: java.time.Instant = LocalDate.of(1, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC)
        private val PAST_LAST: java.time.Instant = LocalDate.of(10_000, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC)

        /** Refuses a day or a moment outside the years 1 to 9999; any other value passes. */
        private fun requireYears(value: Any?) {
            val within = when (value) {
                is LocalDate -> value.year in 1..9999
                is LocalDateTime -> value.year in 1..9999
                is OffsetDateTime -> value.year in 1..9999
                is java.time.Instant -> value >= FIRST && value < PAST_LAST
                else -> true
            }
            if (!within) throw InvalidRequestException("A date is out of the years 1 to 9999: $value")
        }

        internal fun wellFormed(text: String): Boolean {
            var i = 0
            while (i < text.length) {
                val c = text[i]
                if (c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
                    i += 2
                    continue
                }
                if (c.isSurrogate()) return false
                i++
            }
            return true
        }
    }
}
