package br.com.wdc.framework.jooq

import br.com.wdc.framework.domain.exception.InvalidRequestException
import org.jooq.Condition
import org.jooq.Field

/**
 * What to aggregate over a mapping ([JsonQuery.aggregate]): the rows its conditions select, grouped by keys, with one
 * value per measure.
 * ```
 * val rows = QUERY.withAmbient(ambient).aggregate(
 *     AggregateSpec<EnSale>()
 *         .groupBy("day") { t, _ -> DSL.cast(t.SOLD_AT, SQLDataType.DATE) }
 *         .measure("total", Measure.sum("amount"))
 *         .measure("sales", Measure.count())
 *         .where { t, _ -> applyConditions(t, criteria) }
 *         .orderBy("total", desc = true)
 *         .limit(10)
 * )
 * ```
 *
 * With group keys, one result per group (a null key is a group of its own), none over no row; without, one result,
 * also over no row. A key or measure over a name that is not a scalar field of the mapping, a name declared twice, an
 * order by a name that is neither, or a limit that is not positive is refused ([InvalidRequestException]). So is a
 * name that differs from another only in case, or that starts with `agg_`, the prefix of the statement's own names.
 *
 * @param T the mapping's table
 */
class AggregateSpec<T> {

    /** One key of the order of the results: a group key or a measure, by name. */
    data class Order(val by: String, val desc: Boolean)

    internal val groups = LinkedHashMap<String, Measure.Source<T>>()
    internal val measures = LinkedHashMap<String, Measure<T>>()
    internal var where: JsonConditions<T>? = null
        private set
    internal var having: ((Map<String, Field<*>>) -> Condition)? = null
        private set
    internal val orderBy = ArrayList<Order>()
    internal var limit: Int? = null
        private set
    private val per = ArrayList<String>()

    /** A group key over a field of the mapping, by its name, read as the field reads. */
    fun groupBy(name: String, field: String): AggregateSpec<T> = apply {
        declare(name)
        groups[name] = Measure.Source.of(field)
    }

    /** A group key over an expression of the table (a period of a date, a `CASE` of ranges). */
    fun groupBy(name: String, expression: JsonExpression<T>): AggregateSpec<T> = apply {
        declare(name)
        groups[name] = Measure.Source.of(expression)
    }

    /** A value computed per group. */
    fun measure(name: String, measure: Measure<T>): AggregateSpec<T> = apply {
        declare(name)
        measures[name] = measure
    }

    /** The conditions of the rows: typically the repository's translation of its criteria. */
    fun where(where: JsonConditions<T>): AggregateSpec<T> = apply { this.where = where }

    /** `HAVING`, over the expressions of the group keys and the measures, by name. */
    fun having(having: (Map<String, Field<*>>) -> Condition): AggregateSpec<T> = apply { this.having = having }

    /**
     * The next key of the order of the results, ascending with the nulls last, descending with the nulls first. By
     * default, by the group keys in their order; the group keys the order does not name follow it, so the order is
     * total.
     */
    fun orderBy(name: String, desc: Boolean = false): AggregateSpec<T> = apply { orderBy.add(Order(name, desc)) }

    /** The first groups only, in the order (a top-N); none: every group. */
    fun limit(limit: Int): AggregateSpec<T> = apply {
        if (limit < 1) throw InvalidRequestException("aggregate: the limit must be a positive integer, not $limit")
        this.limit = limit
    }

    /**
     * Group keys the limit counts within: the first `limit` groups of each value of these keys
     * (`row_number() OVER (PARTITION BY …)`), in the order — a top-N inside each group of an outer key.
     */
    fun per(vararg keys: String): AggregateSpec<T> = apply { per.addAll(keys) }

    private fun declare(name: String) {
        if (name.isEmpty()) throw InvalidRequestException("aggregate: a key or a measure needs a name")
        if (name.startsWith(RESERVED_PREFIX, ignoreCase = true)) {
            throw InvalidRequestException("aggregate: the names that start with $RESERVED_PREFIX are reserved: $name")
        }
        // a database may fold the case of an alias: two names apart only by case would be one column
        val taken = (groups.keys + measures.keys).firstOrNull { it.equals(name, ignoreCase = true) }
        if (taken == name) throw InvalidRequestException("aggregate: a name is declared twice: $name")
        if (taken != null) {
            throw InvalidRequestException("aggregate: $name and $taken differ only in case")
        }
    }

    internal companion object {
        /** The prefix of the statement's own names (`agg_g`, `agg_r`, `agg_n`): no key or measure takes it. */
        const val RESERVED_PREFIX = "agg_"
    }

    /**
     * The `per` keys, checked: with a limit, each a group key, none twice, and not every one of them.
     *
     * @throws InvalidRequestException otherwise
     */
    internal fun perKeys(): List<String> {
        if (per.isEmpty()) return emptyList()
        if (limit == null) {
            throw InvalidRequestException("aggregate: per counts a limit within groups, and there is no limit")
        }
        for (key in per) {
            if (key !in groups) throw InvalidRequestException("aggregate: per names $key, which is not a group key")
        }
        if (per.toSet().size != per.size) throw InvalidRequestException("aggregate: per names a key twice")
        if (per.size >= groups.size) {
            throw InvalidRequestException("aggregate: per names every group key, so each group would be its own")
        }
        return per.toList()
    }
}
