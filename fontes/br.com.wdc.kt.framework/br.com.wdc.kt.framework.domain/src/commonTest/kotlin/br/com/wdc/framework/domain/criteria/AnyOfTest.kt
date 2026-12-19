package br.com.wdc.framework.domain.criteria

import br.com.wdc.framework.domain.SampleCriteria
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The alternative groups of a criteria: server-side only, refused on the wire. */
class AnyOfTest {

    private class Plain : Criteria {
        override fun criterions(): List<Criterion<*, *>> = emptyList()
    }

    @Test
    fun aCriteriaThatDoesNotDeclareGroups_hasNone() {
        assertTrue(Plain().anyOf.isEmpty())
    }

    @Test
    fun groupsAreKeptInOrder_andTyped() {
        val a = SampleCriteria().name.eq("a")
        val b = SampleCriteria().price.ge(1.5)
        val c = SampleCriteria().withAnyOf(a, b)
        assertEquals(listOf(a, b), c.anyOf)
        val asInterface: Criteria = c
        assertEquals(2, asInterface.anyOf.size)
    }
}
