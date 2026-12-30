package br.com.wdc.framework.jooq

import br.com.wdc.framework.domain.pagination.Counted
import br.com.wdc.framework.domain.repository.DistinctValues
import br.com.wdc.framework.domain.repository.QueryAmbient
import com.google.gson.stream.JsonReader
import org.jooq.Condition
import org.jooq.Field
import org.jooq.Record1
import org.jooq.SelectJoinStep
import org.jooq.SelectQuery
import org.jooq.SortField
import org.jooq.Table

/** Completes a table's query: receives the table instance (with the current alias) and the query. */
typealias JsonWhereClause<T> = (table: T, query: SelectJoinStep<Record1<String>>) -> Unit

/** [JsonWhereClause] in the query's context: its ambient, its joins on demand ([QueryContext.join]). */
typealias JsonContextWhereClause<T> = (table: T, query: SelectJoinStep<Record1<String>>, ctx: QueryContext) -> Unit

/**
 * The conditions on the table's rows, in the query's context, for a statement that reads them more than once (the
 * rows and their count). `null` is no condition.
 */
typealias JsonConditions<T> = (table: T, ctx: QueryContext) -> Condition?

/** The order of the table's rows, in the query's context. */
typealias JsonOrder<T> = (table: T, ctx: QueryContext) -> List<SortField<*>>

/** A column or an expression of the table, in the query's context: a group key, what a measure is over. */
typealias JsonExpression<T> = (table: T, ctx: QueryContext) -> Field<*>

/**
 * Bean ↔ table mapping, built and ready to use — see [JsonQueryBuilder].
 *
 * @param B bean type
 * @param T jOOQ table type
 */
interface JsonQuery<B : Any, T : Table<*>> {

    // :: The ambient

    /** The ambient values this query's statements are asked with; `null` when none. */
    val ambient: QueryAmbient?

    /**
     * This query, its statements asked with the given ambient values: the mapping's callbacks read them from the
     * context ([QueryContext.ambient]). The mapping is static, shared by every request; the values are the request's.
     */
    fun withAmbient(ambient: QueryAmbient?): JsonQuery<B, T>

    /** A context with this query's ambient values, for a statement built by hand (a count, a write's conditions). */
    fun newContext(): QueryContext

    /** Creates an empty bean. */
    fun newBean(): B

    /**
     * Creates a projection bean with all **scalar** fields marked. [adapt] can null out the unwanted ones
     * (a `null` field stays out of the SELECT) or add relations.
     */
    fun newProjectionBean(adapt: ((B) -> Unit)? = null): B

    /** Creates a table instance with the given alias. */
    fun newTable(alias: String): T

    /** Builds the SELECT (without running it). */
    fun select(prjBean: B?, whereClause: JsonWhereClause<T>): SelectQuery<Record1<String>>

    /** Builds the SELECT in an existing context; [isAgg] aggregates the rows into a JSON array (used by relations). */
    fun select(ctx: QueryContext, prjBean: B?, whereClause: JsonWhereClause<T>, isAgg: Boolean): SelectQuery<Record1<String>>

    /** Whether this query knows how to translate its criterion's `OrderBy`. */
    fun hasOrdering(): Boolean

    /** Translates the criterion's `OrderBy` into `ORDER BY`, against the given table. */
    fun orderingOf(table: T, criteria: Any?): List<SortField<*>> = orderingOf(table, criteria, newContext())

    /** Translates the criterion's `OrderBy` into `ORDER BY`, against the given table, in the context. */
    fun orderingOf(table: T, criteria: Any?, ctx: QueryContext): List<SortField<*>>

    /**
     * Builds the aggregated SELECT of a child collection, ordered and/or sliced.
     *
     * A [limit] above `RowCap.MAX_ROWS` is refused; without a limit the collection comes whole — which collection must
     * be asked with a limit is the repository's to say (`RowCap.requireLimit`). Where the dialect allows it, the slice
     * is cut in a derived table correlated with the parent row; elsewhere it is an `IN` over the primary key.
     *
     * **The order is a function of the table**, not a ready list: the child table instance — with that query's
     * unique alias — only exists in here.
     *
     * @param order  translates the criterion into `ORDER BY`; `null` leaves the order to the database
     * @param limit  maximum rows, or `null`
     * @param offset rows to skip, or `null`
     * @throws br.com.wdc.framework.domain.exception.InvalidRequestException if the limit is above the cap
     * @throws UnsupportedOperationException if there is an order and the dialect cannot order inside the aggregation
     * @throws IllegalStateException if there is a slice and the table has no simple primary key
     */
    fun selectOrdered(
        ctx: QueryContext,
        prjBean: B?,
        whereClause: JsonWhereClause<T>,
        order: ((T) -> List<SortField<*>>)?,
        limit: Int?,
        offset: Int?,
    ): SelectQuery<Record1<String>>

    /** The JSON projection field for the table. */
    fun projection(ctx: QueryContext, table: T, prjBean: B?): Field<String>

    /**
     * Whether the projection asks for any field outside the given list.
     *
     * Serves the foreign key shortcut: when the association's projection asks for nothing beyond the key, the
     * value is already in the current row's column, and the subquery to the other side can be skipped.
     */
    fun projectsBeyond(prjBean: B?, fields: Collection<String>): Boolean

    /**
     * The mapping's fields — scalars and association key parts —, in declaration order. Resolves the relations
     * declared with `lazy` before answering.
     */
    fun fields(): List<JsonQueryField<B, T>>

    /**
     * Inserts [bean] and completes it with what the database filled in, in a single round trip.
     *
     * The `INSERT` takes the fields that are table columns (not the derived ones) and that [projection] marks;
     * without a projection, those with a value in the bean. A field whose column is read in the query's context
     * (`{ t, ctx -> … }`) is an expression, not a column, and is never written: a mapping that makes the column of a
     * required field context-read (`NAME` picked by the language) stops writing it, and an insert of a `NOT NULL`
     * column without a default then fails. A field left out gets the column default. A given
     * primary key always goes in; the identity column never does. Then every column comes back to the bean through
     * the same mapping as the fetch: the identity, the defaults, what a trigger changed, and what was written, in the
     * form the column keeps it (a number at the column's scale, a date at its precision) — the bean equals the next
     * read of the row. What comes back null is not written to the bean (the mapping setters take no null).
     *
     * @param onConflictDoNothing discards the conflicting row (`ON CONFLICT DO NOTHING`) instead of failing. On H2
     *   jOOQ emulates it with a `MERGE` by the primary key: there, only a primary key conflict is discarded
     * @return `true` if the row went in; `false` if the conflict discarded it, and then the bean stays as it was
     */
    fun insert(bean: B, projection: B? = null, onConflictDoNothing: Boolean = false): Boolean

    /** Reads a bean from a JSON text. */
    fun parseJson(json: String): B

    /** Reads a bean from the reader, positioned at the start of the object. */
    fun parseJson(reader: JsonReader): B

    /** Runs and returns a single bean, or `null`. */
    fun fetchOne(prjBean: B?, whereClause: JsonWhereClause<T>): B?

    /** Runs and returns the list. */
    fun fetchToList(prjBean: B?, whereClause: JsonWhereClause<T>): List<B>

    // :: The same, the clause in the query's context

    /** [select], the clause in the query's context. */
    fun select(prjBean: B?, whereClause: JsonContextWhereClause<T>): SelectQuery<Record1<String>>

    /** [fetchOne], the clause in the query's context. */
    fun fetchOne(prjBean: B?, whereClause: JsonContextWhereClause<T>): B?

    /** [fetchToList], the clause in the query's context. */
    fun fetchToList(prjBean: B?, whereClause: JsonContextWhereClause<T>): List<B>

    /**
     * The slice of the rows the conditions select, in the order, with how many rows they select in all, in one
     * statement: the count is an uncorrelated subquery of the slice's select list, so that the database may run it
     * once and plan it apart from the slice (the design's intent, not a measure of any engine). When no
     * row comes back and rows were skipped (the slice starts past the last one), the count is asked again, alone.
     *
     * The projection check ([JsonQueryBuilder.setProjectionCheck]) runs, as in [select].
     *
     * @param order the order of the rows; `null` leaves it to the database
     * @param offset rows to skip, `0` for none
     * @param limit rows to return at most, `0` for no limit
     */
    fun fetchAndCount(
        prjBean: B?,
        where: JsonConditions<T>,
        order: JsonOrder<T>?,
        offset: Int = 0,
        limit: Int = 0,
    ): Counted<B>

    /**
     * The rows the spec's conditions select, grouped by its keys, with one value per measure, in its order: see
     * [AggregateSpec] and [Measure].
     *
     * @throws br.com.wdc.framework.domain.exception.InvalidRequestException if the spec does not hold together
     */
    fun aggregate(spec: AggregateSpec<T>): List<AggregateRow>

    /**
     * The values of a scalar field of the mapping in the rows the conditions select, with how many rows hold each, by
     * the rule every backend shares ([DistinctValues]): for a filter panel and an autocomplete.
     *
     * @param field the field, as the mapping names it
     * @param where the conditions; `null` for every row
     * @throws br.com.wdc.framework.domain.exception.InvalidRequestException if the options do not hold together, or
     *   the field cannot be read this way (a date and time, a binary)
     */
    fun distinctValues(field: String, where: JsonConditions<T>?, options: DistinctValues.Options): DistinctValues
}
