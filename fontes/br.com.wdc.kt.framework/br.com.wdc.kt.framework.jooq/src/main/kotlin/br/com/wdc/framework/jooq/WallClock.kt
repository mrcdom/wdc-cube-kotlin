package br.com.wdc.framework.jooq

import java.sql.SQLFeatureNotSupportedException
import java.sql.Types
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
import org.jooq.conf.ParamType
import org.jooq.impl.DSL
import org.jooq.impl.SQLDataType

/**
 * A wall-clock time ([LocalDateTime], a `TIMESTAMP` without time zone) bound to a statement as it is.
 *
 * jOOQ binds a `LocalDateTime` as a `java.sql.Timestamp` (`Timestamp.valueOf`), which passes through the JVM's default
 * zone: a time in that zone's daylight-saving gap (`2026-03-29T02:30` in Berlin) does not exist there, and is written
 * and compared as an hour later. [TYPE] binds the value with `setObject(LocalDateTime)` and reads it with
 * `getObject(LocalDateTime)`, which take no zone, on H2 and on PostgreSQL alike.
 *
 * The mapping uses it wherever it binds or reads a wall-clock time: the insert of an `addLdt` field, the criteria
 * `CriterionTranslator` translates over a `LocalDateTime` column, and the values an aggregate reads. A condition
 * written by hand over such a column binds through jOOQ's default unless it takes [value]
 * (`t.CATALOGUED.eq(WallClock.value(at))`); running the JVM in UTC, which has no gap, avoids the question.
 */
object WallClock {

    /** `TIMESTAMP(6)` bound and read as a `LocalDateTime`, with no zone. */
    val TYPE: DataType<LocalDateTime> = SQLDataType.LOCALDATETIME(6).asConvertedDataType(DirectBinding)

    /** [dateTime] as a bind value of [TYPE]. */
    @Suppress("UNCHECKED_CAST")
    fun value(dateTime: LocalDateTime?): Field<LocalDateTime?> = DSL.`val`(dateTime, TYPE) as Field<LocalDateTime?>

    private object DirectBinding : Binding<LocalDateTime, LocalDateTime> {

        private val identity: Converter<LocalDateTime, LocalDateTime> =
            Converter.ofNullable(LocalDateTime::class.java, LocalDateTime::class.java, { it }, { it })

        override fun converter(): Converter<LocalDateTime, LocalDateTime> = identity

        override fun sql(ctx: BindingSQLContext<LocalDateTime>) {
            if (ctx.render().paramType() == ParamType.INLINED) {
                // written in by hand: a literal of jOOQ's would go through java.sql.Timestamp too
                val value = ctx.value()
                if (value == null) ctx.render().sql("null")
                else ctx.render().sql("timestamp '").sql(value.toString().replace('T', ' ')).sql("'")
            } else {
                ctx.render().sql(ctx.variable())
            }
        }

        override fun register(ctx: BindingRegisterContext<LocalDateTime>) {
            ctx.statement().registerOutParameter(ctx.index(), Types.TIMESTAMP)
        }

        override fun set(ctx: BindingSetStatementContext<LocalDateTime>) {
            val value = ctx.value()
            if (value == null) ctx.statement().setNull(ctx.index(), Types.TIMESTAMP)
            else ctx.statement().setObject(ctx.index(), value)
        }

        override fun get(ctx: BindingGetResultSetContext<LocalDateTime>) {
            ctx.value(ctx.resultSet().getObject(ctx.index(), LocalDateTime::class.java))
        }

        override fun get(ctx: BindingGetStatementContext<LocalDateTime>) {
            ctx.value(ctx.statement().getObject(ctx.index(), LocalDateTime::class.java))
        }

        override fun set(ctx: BindingSetSQLOutputContext<LocalDateTime>) =
            throw SQLFeatureNotSupportedException("a wall-clock time in a user-defined type")

        override fun get(ctx: BindingGetSQLInputContext<LocalDateTime>) =
            throw SQLFeatureNotSupportedException("a wall-clock time in a user-defined type")
    }
}
