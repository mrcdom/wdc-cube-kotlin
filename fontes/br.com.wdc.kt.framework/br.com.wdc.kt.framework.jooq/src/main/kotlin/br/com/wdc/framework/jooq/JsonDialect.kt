package br.com.wdc.framework.jooq

import br.com.wdc.framework.jooq.dialect.H2JsonDialect
import br.com.wdc.framework.jooq.dialect.PostgresJsonDialect
import java.sql.Connection
import org.jooq.Field
import org.jooq.SQLDialect
import org.jooq.SortField

/**
 * JSON generation in native SQL, per database.
 *
 * Fields always go in as **template placeholders** (`{N}`) with the matching `QueryPart`, never as
 * concatenated text — that is what preserves the bind values of filtered subqueries.
 */
interface JsonDialect {

    /** SQL field that produces a JSON object (as text) from the entries. */
    fun jsonObject(entries: List<JsonFieldEntry>): Field<String>

    /** Aggregation that produces a JSON array from several rows — used in 1:N relations. */
    fun jsonArrayAgg(element: Field<String>): Field<String>

    /**
     * Same, with the order defined **inside** the aggregation.
     *
     * The order has to go in here, not as the query's `ORDER BY`: the collection comes from a subquery
     * correlated with the parent row, and wrapping it in a derived table — where an `ORDER BY` would fit — puts
     * the correlation out of reach.
     *
     * The default returns the aggregation **without order**; callers check [supportsOrderedAggregation] first.
     */
    fun jsonArrayAgg(element: Field<String>, order: List<SortField<*>>?): Field<String> = jsonArrayAgg(element)

    /** Whether this dialect can order inside the aggregation. */
    fun supportsOrderedAggregation(): Boolean = false

    /**
     * Whether a derived table inside a correlated subquery may refer to the outer row. Where it may (PostgreSQL), the
     * slice of a collection is cut in a derived table and aggregated from it, reading the rows once; where it may not
     * (H2 answers that the outer column is not found), the slice is an `IN` over the primary key.
     *
     * H2, up to 2.6.260, takes neither this nor `LATERAL`: its issues 1934 ("Column a.ID not found") and 1816 ("Add
     * support for LATERAL / APPLY"), both open. Worth trying again when one of them closes.
     */
    fun supportsCorrelatedDerivedTable(): Boolean = false

    /** Database preparation, once at bootstrap (e.g. H2 registers the `TO_BASE64` function). */
    fun initialize(connection: Connection) {
        // nothing to do by default
    }

    companion object {
        /**
         * The JSON dialect of the given database.
         *
         * @throws UnsupportedOperationException for a database without a dialect — only H2 and PostgreSQL are supported
         *         and tested; guessing another's syntax would produce wrong SQL or, worse, truncated JSON
         */
        fun of(dialect: SQLDialect): JsonDialect = when (dialect.family()) {
            SQLDialect.H2 -> H2JsonDialect
            SQLDialect.POSTGRES -> PostgresJsonDialect
            else -> throw UnsupportedOperationException("no JsonDialect for ${dialect.family()}; supported: H2, POSTGRES")
        }
    }
}
