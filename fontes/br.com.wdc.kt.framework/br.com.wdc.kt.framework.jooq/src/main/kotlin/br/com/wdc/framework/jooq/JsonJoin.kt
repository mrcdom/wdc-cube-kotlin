package br.com.wdc.framework.jooq

import org.jooq.Condition
import org.jooq.Table

/**
 * A table joined to the rows of a mapping **on demand**: only the statements whose column getters, conditions or
 * orderings ask for it ([QueryContext.join]) read it, through a `LEFT JOIN` of the select that reads the row — the
 * root's, the slice's, the count's, a collection's, an aggregate's. Asked twice for the same row, it is joined once.
 *
 * It is meant for what a correlated subquery would ask once per row (a sort key on another table, a sum over a
 * child table): a join, or a derived table aggregated once (`LEFT JOIN (SELECT product_id, sum(quantity) … GROUP BY
 * product_id) s`), gives the database the chance to read the other side once. Which form is cheaper for a given
 * statement is the database's plan to say, not this class's.
 * ```
 * val CATEGORY = JsonJoin<EnProduct, EnCategory>("category") { t, ctx, alias ->
 *     val c = EN_CATEGORY.`as`(alias)
 *     JsonJoin.Spec(c, c.ID.eq(t.CATEGORY_ID))
 * }
 *
 * // in an ordering (or a condition, or a column getter) of the products' mapping
 * val c = ctx.join(t, CATEGORY)
 * listOf(c.NAME.asc(), t.ID.asc())
 * ```
 *
 * The join is a `LEFT JOIN`: the row stays when the other side has nothing, and the joined columns read `NULL`. It
 * must not multiply the rows — join by a key of the other side (a table's primary key, a derived table grouped by the
 * correlated column). Nothing checks it: a join that matches two rows of the other side repeats the row, in the slice
 * and in the count alike.
 *
 * @param T the table of the mapping's row
 * @param J the joined table
 * @property name names the join: its alias is the row's alias followed by it (`p2_category`)
 * @param builder the joined table under the given alias and its correlation with the row; it may read the query's
 *   ambient
 */
class JsonJoin<T : Table<*>, J : Table<*>>(
    val name: String,
    private val builder: (table: T, ctx: QueryContext, alias: String) -> Spec<J>,
) {

    /** What the join adds to the query: `LEFT JOIN <table> ON <on>`. */
    data class Spec<J : Table<*>>(val table: J, val on: Condition)

    internal fun build(table: T, ctx: QueryContext, alias: String): Spec<J> = builder(table, ctx, alias)
}
