package br.com.wdc.framework.jooq

import java.sql.SQLFeatureNotSupportedException
import java.sql.Types
import org.jooq.Binding
import org.jooq.BindingGetResultSetContext
import org.jooq.BindingGetSQLInputContext
import org.jooq.BindingGetStatementContext
import org.jooq.BindingRegisterContext
import org.jooq.BindingSQLContext
import org.jooq.BindingSetSQLOutputContext
import org.jooq.BindingSetStatementContext
import org.jooq.Converter
import org.jooq.conf.ParamType
import org.jooq.impl.DSL
import org.jooq.impl.SQLDataType

/**
 * Bytes (a [ByteArray], a `VARBINARY`, `BINARY`, `BLOB` or `BYTEA`) bound to a statement and read from it as they are.
 *
 * jOOQ binds a `byte[]` on H2 as a `Blob` it makes on the connection, and H2 keeps each such temporary value in the
 * session until its `LOB_TIMEOUT` (five minutes by default) has passed: every image written held copies of itself in
 * memory that long, on a pooled connection that never closes. [BytesBinding] binds with `setBytes` and reads with `getBytes`,
 * on H2 and on PostgreSQL alike.
 *
 * `GenerateJooqSchema` gives every binary column this type, so whatever uses a generated column binds through it: an
 * insert, an update, a condition written by hand. A column declared another way binds through jOOQ's own unless it is
 * declared with this binding.
 */
object Binary {

    /** The binding of a binary column; `GenerateJooqSchema` names it. */
    class BytesBinding : Binding<ByteArray, ByteArray> {

        private val identity: Converter<ByteArray, ByteArray> =
            Converter.ofNullable(ByteArray::class.java, ByteArray::class.java, { it }, { it })

        override fun converter(): Converter<ByteArray, ByteArray> = identity

        override fun sql(ctx: BindingSQLContext<ByteArray>) {
            val render = ctx.render()
            // written in: jOOQ's own literal of the dialect
            if (render.paramType() == ParamType.INLINED) render.visit(DSL.inline(ctx.value(), SQLDataType.VARBINARY))
            else render.sql(ctx.variable())
        }

        override fun register(ctx: BindingRegisterContext<ByteArray>) {
            ctx.statement().registerOutParameter(ctx.index(), Types.VARBINARY)
        }

        override fun set(ctx: BindingSetStatementContext<ByteArray>) {
            val value = ctx.value()
            if (value == null) ctx.statement().setNull(ctx.index(), Types.VARBINARY)
            else ctx.statement().setBytes(ctx.index(), value)
        }

        override fun get(ctx: BindingGetResultSetContext<ByteArray>) {
            ctx.value(ctx.resultSet().getBytes(ctx.index()))
        }

        override fun get(ctx: BindingGetStatementContext<ByteArray>) {
            ctx.value(ctx.statement().getBytes(ctx.index()))
        }

        override fun set(ctx: BindingSetSQLOutputContext<ByteArray>) {
            throw SQLFeatureNotSupportedException("bytes in a user-defined type")
        }

        override fun get(ctx: BindingGetSQLInputContext<ByteArray>) {
            throw SQLFeatureNotSupportedException("bytes in a user-defined type")
        }
    }
}
