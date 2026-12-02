package br.com.wdc.framework.jooq

import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.repository.RowCap
import org.jooq.DSLContext

/**
 * Building context of **one** query: generates unique aliases (root and subqueries do not collide) and gives
 * access to the [DSLContext], which is injected — see [JsonQueryBuilder.setDSLContextSupplier].
 */
class QueryContext internal constructor(private val jooq: DSLContext, private val maxCollectionDepth: Int) {

    constructor(jooq: DSLContext) : this(jooq, RowCap.MAX_COLLECTION_DEPTH)

    /** How many collections the relation being built is inside of. */
    private var collectionDepth = 0

    private var uniqueInt = 0

    fun alias(name: String): String = name + nextUniqueInt()

    fun nextUniqueInt(): Int = ++uniqueInt

    fun dsl(): DSLContext = jooq

    /**
     * Builds the subquery of the collection [fn], one level deeper. The limit counts collections, not entities: what
     * multiplies is a collection inside the rows of another, whichever the entities are.
     *
     * @throws InvalidRequestException if the collection is deeper than the query allows
     */
    internal fun <R> insideCollection(fn: String, build: () -> R): R {
        if (collectionDepth >= maxCollectionDepth) {
            throw InvalidRequestException(
                "The collection '$fn' is nested too deep: a projection nests at most $maxCollectionDepth collections"
            )
        }
        collectionDepth++
        try {
            return build()
        } finally {
            collectionDepth--
        }
    }
}
