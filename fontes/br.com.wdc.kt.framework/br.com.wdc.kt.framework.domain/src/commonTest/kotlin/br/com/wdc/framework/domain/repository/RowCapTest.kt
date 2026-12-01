package br.com.wdc.framework.domain.repository

import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.projection.ProjectionList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RowCapTest {

    @Test
    fun aNegativeSlice_orALimitAboveTheCap_isRefused() {
        assertFailsWith<InvalidRequestException> { RowCap.checkSlice(offset = -1, limit = 0) }
        assertFailsWith<InvalidRequestException> { RowCap.checkSlice(offset = 0, limit = -1) }
        assertFailsWith<InvalidRequestException> { RowCap.checkSlice(offset = 0, limit = RowCap.MAX_ROWS + 1) }
        RowCap.checkSlice(offset = 5, limit = RowCap.MAX_ROWS)
    }

    @Test
    fun withoutALimit_theQueryAsksOneRowPastTheCap_andMoreThanTheCapIsRefused() {
        assertEquals(RowCap.MAX_ROWS + 1, RowCap.queryLimit(offset = 0, limit = 0))
        assertEquals(10, RowCap.queryLimit(offset = 0, limit = 10))
        val atTheCap = List(RowCap.MAX_ROWS) { it }
        assertEquals(atTheCap, RowCap.fetched(requestedLimit = 0, rows = atTheCap))
        assertFailsWith<InvalidRequestException> { RowCap.fetched(requestedLimit = 0, rows = atTheCap + 0) }
    }

    @Test
    fun aPage_isFromZero_andHoldsOneToTheCapRows() {
        assertFailsWith<InvalidRequestException> { RowCap.checkPage(page = -1, pageSize = 10) }
        assertFailsWith<InvalidRequestException> { RowCap.checkPage(page = 0, pageSize = 0) }
        assertFailsWith<InvalidRequestException> { RowCap.checkPage(page = 0, pageSize = RowCap.MAX_ROWS + 1) }
        RowCap.checkPage(page = 3, pageSize = RowCap.MAX_ROWS)
    }

    @Test
    fun aProjectedCollection_refusesANegativeSlice() {
        assertFailsWith<InvalidRequestException> { ProjectionList(Unit, null, limit = -1) }
        assertFailsWith<InvalidRequestException> { ProjectionList(Unit, null, offset = -1) }
        ProjectionList(Unit, null, limit = 0, offset = 0)
    }
}
