package br.com.wdc.framework.domain.pagination

/**
 * A slice of the rows a query matches, with how many it matches in all: what a list shows, and the total its pager
 * counts from.
 *
 * @param items      the rows of the slice
 * @param totalItems how many rows match, the slice aside
 */
class Counted<T>(items: List<T>, val totalItems: Int) {

    /** The rows of the slice: a copy of the list given. */
    val items: List<T> = items.toList()

    override fun equals(other: Any?): Boolean =
        other is Counted<*> && items == other.items && totalItems == other.totalItems

    override fun hashCode(): Int = 31 * items.hashCode() + totalItems

    override fun toString(): String = "Counted(items=$items, totalItems=$totalItems)"
}
