package br.com.wdc.framework.commons.util

/**
 * The pages of a list of [total] rows, [size] a page, counted from 1 as a person counts: what a presenter keeps a page
 * asked for within ([clamp]), and starts its query's slice at ([offsetOf]).
 *
 * ```kotlin
 * val count = PageCount(total, PAGE_SIZE)
 * scope.pages = count.pages
 * page = count.clamp(asked)          // 0, -3 or 9999: a page that exists
 * ```
 *
 * @throws IllegalArgumentException if [total] is negative or [size] is less than 1
 */
data class PageCount(val total: Long, val size: Int) {

    init {
        require(total >= 0) { "total must be 0 or more: $total" }
        require(size >= 1) { "size must be 1 or more: $size" }
    }

    /** How many pages there are: at least one, the empty list's; a count past [Int.MAX_VALUE] counts as it. */
    val pages: Int
        get() {
            // no overflow: the remainder is added after the division
            val pages = total / size + if (total % size == 0L) 0 else 1
            return pages.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        }

    /** [page] kept within the pages: 1 for one before the first, the last for one past it. */
    fun clamp(page: Int): Int = page.coerceIn(1, pages)

    /**
     * The row [page] starts at, counted from 0: the offset of its query's slice.
     *
     * @throws IllegalArgumentException if [page] is less than 1
     */
    fun offsetOf(page: Int): Long {
        require(page >= 1) { "a page is 1 or more: $page" }
        return (page - 1).toLong() * size
    }

    companion object {
        /**
         * How many pages [total] rows make, [size] a page; 1 while the size is not known yet (less than 1: a view
         * that has not measured itself), so a view can draw before it.
         */
        fun pagesOf(total: Long, size: Int): Int = if (size < 1) 1 else PageCount(total.coerceAtLeast(0), size).pages
    }
}
