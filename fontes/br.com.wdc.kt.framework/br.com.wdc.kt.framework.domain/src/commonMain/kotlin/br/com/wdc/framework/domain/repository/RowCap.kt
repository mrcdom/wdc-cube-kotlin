package br.com.wdc.framework.domain.repository

import br.com.wdc.framework.domain.exception.InvalidRequestException

/**
 * The most rows a query of a repository returns, and the slices it accepts — part of the repository's contract, the
 * same in-process and through a REST API.
 *
 * A negative `offset` or `limit` is refused, and so is a `limit` or page size above the cap. A `fetch` without a limit
 * that would bring more rows is refused too, instead of cut short: a list cut at the cap would look complete to whoever
 * shows it. The caller pages it with `limit` and `offset`, or with `fetchPage`.
 *
 * The same holds for each **collection** a projection asks for (the items of a purchase): its `limit` is refused above
 * the cap, and without a limit a collection of more rows than the cap is refused, for every row that has one. And
 * collections go at most [MAX_COLLECTION_DEPTH] deep in a projection — a collection inside the rows of another one —,
 * whatever the entities: each level multiplies what the level above may bring.
 *
 * An implementation of [ReadOnlyRepository.fetch] queries with [queryLimit] and returns through [fetched]; the default
 * [ReadOnlyRepository.fetchPage] checks the page with [checkPage]; a remote client checks before sending.
 */
object RowCap {

    const val MAX_ROWS = 1000

    /**
     * How many collections a projection nests on one way down, by default: a collection, and one more inside each of
     * its rows. A mapping that needs more says so where it is declared.
     */
    const val MAX_COLLECTION_DEPTH = 2

    /**
     * Checks the slice of a `fetch`, as the client of a remote repository does before sending it.
     *
     * @throws InvalidRequestException if the offset or the limit is negative, or the limit is above the cap
     */
    fun checkSlice(offset: Int, limit: Int) {
        if (offset < 0) throw InvalidRequestException("'offset' must not be negative")
        if (limit < 0) throw InvalidRequestException("'limit' must not be negative")
        if (limit > MAX_ROWS) throw InvalidRequestException("'limit' above the maximum of $MAX_ROWS rows")
    }

    /**
     * The limit to query with: the requested one, or, when there is none (`0`), one row past the cap — which tells
     * "exactly the cap" from "more than it".
     *
     * @throws InvalidRequestException if the slice is refused ([checkSlice])
     */
    fun queryLimit(offset: Int, limit: Int): Int {
        checkSlice(offset, limit)
        return if (limit == 0) MAX_ROWS + 1 else limit
    }

    /**
     * The rows of a `fetch`, checked against the cap when the request had no limit.
     *
     * @throws InvalidRequestException if a query without limit brought more rows than the cap
     */
    fun <E> fetched(requestedLimit: Int, rows: List<E>): List<E> {
        if (requestedLimit == 0 && rows.size > MAX_ROWS) {
            throw InvalidRequestException("More than $MAX_ROWS rows: page the query with limit and offset")
        }
        return rows
    }

    /**
     * @throws InvalidRequestException if the page is negative, or the page size is not between 1 and the cap — a page
     *   of 0 rows would be the whole table
     */
    fun checkPage(page: Int, pageSize: Int) {
        if (page < 0) throw InvalidRequestException("'page' must not be negative")
        if (pageSize !in 1..MAX_ROWS) throw InvalidRequestException("'pageSize' must be between 1 and $MAX_ROWS")
    }
}
