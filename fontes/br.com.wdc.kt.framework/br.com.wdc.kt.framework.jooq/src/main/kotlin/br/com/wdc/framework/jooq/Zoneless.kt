package br.com.wdc.framework.jooq

import java.sql.SQLFeatureNotSupportedException
import java.sql.Types
import java.time.LocalDate
import java.time.LocalDateTime
import org.jooq.Binding
import org.jooq.BindingGetResultSetContext
import org.jooq.BindingGetSQLInputContext
import org.jooq.BindingGetStatementContext
import org.jooq.BindingRegisterContext
import org.jooq.BindingSQLContext
import org.jooq.BindingSetSQLOutputContext
import org.jooq.BindingSetStatementContext
import org.jooq.Converter
import org.jooq.DataType
import org.jooq.Field
import org.jooq.RenderContext
import org.jooq.conf.ParamType
import org.jooq.impl.DSL
import org.jooq.impl.SQLDataType

/**
 * A day ([LocalDate], a `DATE`) and a wall-clock time ([LocalDateTime], a `TIMESTAMP` without time zone) bound to a
 * statement and read from it as they are.
 *
 * jOOQ binds them as a `java.sql.Date` and a `java.sql.Timestamp`, which pass through the JVM's default zone and its
 * calendar: a time in that zone's daylight-saving gap (`2026-03-29T02:30` in Berlin) does not exist there, and is
 * written and compared as an hour later; a day before 1582 is counted in the Julian calendar, so `0001-01-01` comes
 * back as `0000-12-29`. [DAY] and [WALL_CLOCK] bind with `setObject` and read with `getObject` of the `java.time`
 * class, which take no zone, on H2 and on PostgreSQL alike.
 *
 * `GenerateJooqSchema` gives every `DATE` and `TIMESTAMP` column these types, so whatever uses a generated column binds
 * through them: an insert, an update, [ChangedColumns], a criterion, a condition written by hand. The mapping's insert,
 * [ChangedColumns], [CriterionTranslator] and an aggregate take a column made another way through [of]; a value with
 * no column (`DSL.val(at)`) binds through jOOQ's own unless it is made with [value]
 * (`t.CATALOGUED.eq(Zoneless.value(at))`).
 */
object Zoneless {

    /** `DATE`, bound and read as a [LocalDate]. */
    val DAY: DataType<LocalDate> = SQLDataType.LOCALDATE.asConvertedDataType(DayBinding())

    /** `TIMESTAMP(6)`, bound and read as a [LocalDateTime]. */
    val WALL_CLOCK: DataType<LocalDateTime> = SQLDataType.LOCALDATETIME(6).asConvertedDataType(WallClockBinding())

    /** [day] as a bind value of [DAY]. */
    @Suppress("UNCHECKED_CAST")
    fun value(day: LocalDate?): Field<LocalDate?> = DSL.`val`(day, DAY) as Field<LocalDate?>

    /** [dateTime] as a bind value of [WALL_CLOCK]. */
    @Suppress("UNCHECKED_CAST")
    fun value(dateTime: LocalDateTime?): Field<LocalDateTime?> = DSL.`val`(dateTime, WALL_CLOCK) as Field<LocalDateTime?>

    /**
     * [field] bound through these types when it holds a day or a wall-clock time and is not bound through them
     * already; any other field as it is.
     */
    @Suppress("UNCHECKED_CAST")
    fun <T> of(field: Field<T>): Field<T> = when {
        field.binding is Direct<*> -> field
        // with the digits the column declares, which a write cuts a moment at (DataGuard.cut)
        field.type == LocalDateTime::class.java -> {
            val declared = field.dataType
            val type = if (declared.precisionDefined()) WALL_CLOCK.precision(declared.precision()) else WALL_CLOCK
            (field as Field<LocalDateTime>).coerce(type) as Field<T>
        }
        field.type == LocalDate::class.java -> (field as Field<LocalDate>).coerce(DAY) as Field<T>
        else -> field
    }

    /** The binding of a `TIMESTAMP` without time zone; `GenerateJooqSchema` names it. */
    class WallClockBinding : Direct<LocalDateTime>(LocalDateTime::class.java, Types.TIMESTAMP, "timestamp", "timestamp(6)") {
        // with its seconds always: `LocalDateTime.toString` leaves them out when they are zero
        override fun literal(value: LocalDateTime): String = LITERAL.format(value)
    }

    private val LITERAL = java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSSSSS")

    /** The binding of a `DATE`; `GenerateJooqSchema` names it. */
    class DayBinding : Direct<LocalDate>(LocalDate::class.java, Types.DATE, "date", "date") {
        override fun literal(value: LocalDate): String = value.toString()
    }

    /** A value bound and read by its own class, with no conversion. */
    sealed class Direct<T : Any>(
        private val type: Class<T>,
        private val sqlType: Int,
        private val keyword: String,
        private val typeName: String,
    ) : Binding<T, T> {

        private val identity: Converter<T, T> = Converter.ofNullable(type, type, { it }, { it })

        /** The text of the literal, inside its quotes. */
        protected abstract fun literal(value: T): String

        override fun converter(): Converter<T, T> = identity

        override fun sql(ctx: BindingSQLContext<T>) {
            val render = ctx.render()
            when {
                render.paramType() == ParamType.INLINED -> {
                    // written in: a literal of jOOQ's own passes through java.sql too
                    val value = ctx.value()
                    if (value == null) render.sql("null") else render.sql(keyword).sql(" '").sql(literal(value)).sql("'")
                }
                render.castMode() == RenderContext.CastMode.NEVER -> render.sql(ctx.variable())
                // typed, as jOOQ's own: where nothing else says the type (a value selected, H2's MERGE), the database
                // cannot tell it
                else -> render.sql("cast(").sql(ctx.variable()).sql(" as ").sql(typeName).sql(")")
            }
        }

        override fun register(ctx: BindingRegisterContext<T>) {
            ctx.statement().registerOutParameter(ctx.index(), sqlType)
        }

        override fun set(ctx: BindingSetStatementContext<T>) {
            val value = ctx.value()
            if (value == null) ctx.statement().setNull(ctx.index(), sqlType)
            else ctx.statement().setObject(ctx.index(), value)
        }

        override fun get(ctx: BindingGetResultSetContext<T>) {
            ctx.value(ctx.resultSet().getObject(ctx.index(), type))
        }

        override fun get(ctx: BindingGetStatementContext<T>) {
            ctx.value(ctx.statement().getObject(ctx.index(), type))
        }

        override fun set(ctx: BindingSetSQLOutputContext<T>) {
            throw SQLFeatureNotSupportedException("a $keyword in a user-defined type")
        }

        override fun get(ctx: BindingGetSQLInputContext<T>) {
            throw SQLFeatureNotSupportedException("a $keyword in a user-defined type")
        }
    }
}
