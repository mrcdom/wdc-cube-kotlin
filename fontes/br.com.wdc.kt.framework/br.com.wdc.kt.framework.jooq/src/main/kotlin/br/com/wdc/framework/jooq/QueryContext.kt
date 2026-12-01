package br.com.wdc.framework.jooq

import org.jooq.DSLContext

/**
 * Building context of **one** query: generates unique aliases (root and subqueries do not collide) and gives
 * access to the [DSLContext], which is injected — see [JsonQueryBuilder.setDSLContextSupplier].
 */
class QueryContext(private val jooq: DSLContext) {

    private var uniqueInt = 0

    fun alias(name: String): String = name + nextUniqueInt()

    fun nextUniqueInt(): Int = ++uniqueInt

    fun dsl(): DSLContext = jooq

    /** A mapping whose projection is being built, and whether it was reached as the one row of a 1:1 relation. */
    private class Step(val query: Any, val single: Boolean)

    /** The mappings being projected, from the root of the query down to the relation being built. */
    private val path = ArrayList<Step>()

    /** Builds a relation's subquery with [query] on the path. */
    internal fun <R> within(query: Any, single: Boolean, build: () -> R): R {
        path.add(Step(query, single))
        try {
            return build()
        } finally {
            path.removeAt(path.lastIndex)
        }
    }

    /** Builds a projection with [query] as the root of the path, when nothing is on it yet. */
    internal fun <R> withRoot(query: Any, build: () -> R): R = if (path.isEmpty()) within(query, single = false, build) else build()

    /**
     * Whether a collection of [elements], asked from the mapping now being projected, would repeat for each element
     * the collection it already belongs to: the mapping was reached as an element's 1:1 relation, and [elements] is
     * already on the way down to it (an item's purchase, and that purchase's items).
     */
    internal fun repeatsAnElementOf(elements: Any): Boolean =
        path.lastOrNull()?.single == true && path.any { it.query === elements }
}
