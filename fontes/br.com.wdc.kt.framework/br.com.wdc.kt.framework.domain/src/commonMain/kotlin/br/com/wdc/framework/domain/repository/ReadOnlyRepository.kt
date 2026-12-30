package br.com.wdc.framework.domain.repository

import br.com.wdc.framework.domain.pagination.Counted
import br.com.wdc.framework.domain.pagination.Page

/**
 * Contract of a **read-only** repository: query, count and paginate (a slice with its total, [fetchAndCount]).
 *
 * It serves two situations:
 *
 * - **data that isn't written through here** — a dashboard view, a report, an aggregate computed in the
 *   database. Whoever exposes it implements only this contract, without having to invent what to do with an
 *   `insert`;
 * - **code that only reads** — a service that declares a dependency on `ReadOnlyRepository` says, through the
 *   type, that it changes nothing, and accepts both a read-only repository and a full one.
 *
 * [Repository] extends this contract with the write operations.
 *
 * @param E entity type (or view row type)
 * @param C search criteria type
 * @param K key type
 */
interface ReadOnlyRepository<E, C, K> {

    suspend fun count(criteria: C): Int

    /**
     * Fetches by the criteria. `0` in [offset] or [limit] means "no skip" / "no limit" — within [RowCap]: a negative
     * slice or a limit above the cap is refused, and so is a query without limit that would bring more rows than it.
     *
     * Mind the positional order: `fetch(c, 10)` skips 10 rows. To limit, name it: `fetch(c, limit = 10)`.
     */
    suspend fun fetch(criteria: C, offset: Int = 0, limit: Int = 0): List<E>

    /**
     * The slice [offset]/[limit] of the rows the criteria match, as [fetch] gives it, with how many rows match in all.
     * Here, a fetch and a count; a repository over a database answers it in one statement (`JsonQuery.fetchAndCount`
     * of `framework-jooq`).
     */
    suspend fun fetchAndCount(criteria: C, offset: Int = 0, limit: Int = 0): Counted<E> {
        RowCap.checkSlice(offset, limit)
        val items = fetch(criteria, offset, limit)
        return Counted(items, count(criteria))
    }

    /**
     * One page: [page] from 0, [pageSize] from 1 to [RowCap.MAX_ROWS] — a page of 0 rows would be the whole table —,
     * with the total ([fetchAndCount]): one query when the page is there. Past the last page it answers the last one,
     * and with no row at all the first, empty — [Page.page] says which page it is: an address kept from before, or
     * rows gone since, still show a page. Only then is it asked again, from the total.
     */
    suspend fun fetchPage(criteria: C, page: Int, pageSize: Int): Page<E> {
        RowCap.checkPage(page, pageSize)
        // in Long: page * pageSize in Int wraps around, and a page far past the end would come back as some page near
        // the start. No row is that far (the count is an Int): only the count is asked, as for any page past the end
        val offset = page.toLong() * pageSize
        val counted = if (offset > Int.MAX_VALUE) {
            Counted(emptyList(), count(criteria))
        } else {
            fetchAndCount(criteria, offset.toInt(), pageSize)
        }
        if (counted.items.isNotEmpty() || page == 0) {
            return Page.of(counted.items, page, pageSize, counted.totalItems)
        }
        if (counted.totalItems == 0) {
            return Page.of(emptyList(), 0, pageSize, 0)
        }
        // past the last page: the last one, as the total says; rows gone meanwhile leave it as it comes
        val last = (counted.totalItems - 1) / pageSize
        val lastPage = fetchAndCount(criteria, last * pageSize, pageSize)
        return Page.of(lastPage.items, last, pageSize, lastPage.totalItems)
    }

    /**
     * Fetches by key. Implemented in each entity's interface, as a default that builds the `XxxCriteria` with
     * equality on the key and delegates to [fetch] — so fetching by id is the same query as the others, with the
     * same handling of projection, security and transaction.
     *
     * @param projection `null` projects [ownFieldsProjection]
     * @return the entity, or `null` if there is no row with that key
     */
    suspend fun fetchById(id: K, projection: E? = null): E?

    /**
     * The entity's own fields; associations by key only; no collection nor derived field.
     *
     * It is the default projection: what a query brings when the criteria doesn't say.
     */
    fun ownFieldsProjection(): E
}
