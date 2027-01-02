package br.com.wdc.framework.commons.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PageCountTest {

    @Test
    fun thePagesOfATotal_atLeastOne() {
        assertEquals(1, PageCount(0, 25).pages)
        assertEquals(1, PageCount(25, 25).pages)
        assertEquals(2, PageCount(26, 25).pages)
        assertEquals(4, PageCount(100, 25).pages)
        assertEquals(Int.MAX_VALUE, PageCount(Long.MAX_VALUE, 1).pages, "a count past an Int counts as the most")
        assertEquals(Int.MAX_VALUE, PageCount(Long.MAX_VALUE, 2).pages, "no overflow on the way")
    }

    @Test
    fun aPageAsked_isKeptWithinThem() {
        val count = PageCount(60, 25)
        assertEquals(1, count.clamp(0))
        assertEquals(1, count.clamp(-3))
        assertEquals(1, count.clamp(Int.MIN_VALUE))
        assertEquals(2, count.clamp(2))
        assertEquals(3, count.clamp(9999))
        assertEquals(1, PageCount(0, 25).clamp(4), "an empty list has its one page")
    }

    @Test
    fun aPageStartsAtItsOffset() {
        val count = PageCount(60, 25)
        assertEquals(0, count.offsetOf(1))
        assertEquals(50, count.offsetOf(3))
        assertEquals((Int.MAX_VALUE - 1).toLong() * 25, count.offsetOf(Int.MAX_VALUE), "no overflow")
        assertFailsWith<IllegalArgumentException> { count.offsetOf(0) }
    }

    @Test
    fun aTotalOrSizeThatIsNone_isRefused() {
        assertFailsWith<IllegalArgumentException> { PageCount(-1, 25) }
        assertFailsWith<IllegalArgumentException> { PageCount(10, 0) }
    }

    @Test
    fun beforeTheSizeIsKnown_thereIsOnePage() {
        // a view draws before it measured itself: its page size is -1 then, or 0
        assertEquals(1, PageCount.pagesOf(42, -1))
        assertEquals(1, PageCount.pagesOf(42, 0))
        assertEquals(1, PageCount.pagesOf(-5, 10), "a total that is none counts as an empty list")
        assertEquals(5, PageCount.pagesOf(42, 10))
    }
}
