package br.com.wdc.framework.jooq

import br.com.wdc.framework.domain.exception.ConstraintViolationException
import br.com.wdc.framework.domain.exception.InvalidRequestException
import java.math.BigDecimal
import java.sql.SQLException
import org.jooq.DSLContext
import org.jooq.ExecuteContext
import org.jooq.ExecuteListener
import org.jooq.Query

/**
 * What every statement of a repository goes through, whoever calls it — a presenter in the server or the REST API.
 * Install it on the `DSLContext` (`DefaultConfiguration().set(DataGuard())`, or [DataGuard.configure]):
 *
 * - a value no column can hold is refused before the statement runs ([InvalidRequestException]): text with half of a
 *   surrogate pair, which a database may store and then fail to read back (H2 does: every listing of the table fails
 *   with it), and a NaN or infinite number;
 * - a change the data refuses (SQLState class 23: a reference to a row that does not exist, a required field without a
 *   value, a value already taken) becomes a [ConstraintViolationException]: the request is wrong, not the server.
 */
class DataGuard : ExecuteListener {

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

        /** Whether [dsl] has a data guard: a statement run past jOOQ (straight JDBC) then applies it by hand. */
        fun isOn(dsl: DSLContext): Boolean =
            dsl.configuration().executeListenerProviders().any { it.provide() is DataGuard }

        /** Runs [block], a JDBC call; with [guarded], a constraint violation comes out as [ConstraintViolationException]. */
        inline fun <T> translating(guarded: Boolean, block: () -> T): T =
            try {
                block()
            } catch (e: SQLException) {
                if (!guarded) throw e
                throw violationOf(e) ?: e
            }

        /** The [ConstraintViolationException] of [e] when it is one (SQLState class 23); otherwise `null`. */
        fun violationOf(e: SQLException): ConstraintViolationException? {
            val state = e.sqlState ?: return null
            if (!state.startsWith("23")) return null
            return ConstraintViolationException(
                when (state) {
                    "23502" -> "A required field has no value"
                    "23503", "23506" -> "A reference to a row that does not exist, or a row that is still referenced"
                    "23505" -> "A value that is already taken"
                    else -> "The data refuses the change"
                },
            )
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
            }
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
