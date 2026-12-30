package br.com.wdc.store.api.impl

import br.com.wdc.framework.domain.repository.RowCap
import br.com.wdc.store.api.StoreApi
import kotlin.test.Test
import kotlin.test.assertEquals

class StoreApiRowCapTest {

    /** The contract states the cap its clients see; the server's reads have their own, and the two are the same. */
    @Test
    fun theRowsAListActionAnswers_areTheRowsTheServerReads() {
        assertEquals(RowCap.MAX_ROWS, StoreApi.MAX_ROWS)
    }
}
