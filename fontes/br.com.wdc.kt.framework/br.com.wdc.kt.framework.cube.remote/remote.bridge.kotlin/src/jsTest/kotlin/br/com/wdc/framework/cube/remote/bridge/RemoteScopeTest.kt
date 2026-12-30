package br.com.wdc.framework.cube.remote.bridge

import kotlin.test.Test
import kotlin.test.assertEquals

/** How a scope's list of texts reads, its items that are none included. */
class RemoteScopeTest {

    private val scope = RemoteScope(JSON.parse<dynamic>("""{"levels": ["INFO", null, "ERROR"], "names": ["a"]}"""))

    @Test
    fun aNullItem_readsAsNull_inItsPlace() {
        assertEquals(listOf("INFO", null, "ERROR"), scope.nullableStrings("levels"))
        assertEquals(listOf("a"), scope.nullableStrings("names"))
    }

    @Test
    fun anAbsentList_isEmpty() {
        assertEquals(emptyList(), scope.nullableStrings("missing"))
    }
}
