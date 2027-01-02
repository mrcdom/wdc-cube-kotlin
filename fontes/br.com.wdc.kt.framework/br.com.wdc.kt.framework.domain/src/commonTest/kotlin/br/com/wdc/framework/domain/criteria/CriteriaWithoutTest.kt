package br.com.wdc.framework.domain.criteria

import br.com.wdc.framework.domain.SampleCriteria
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CriteriaWithoutTest {

    private fun copyOf(source: SampleCriteria) =
        SampleCriteria().withAnyOf(*source.anyOf.toTypedArray()).also { it.orderBy = source.orderBy }

    @Test
    fun without_leavesTheNamedFieldsOut_andCopiesTheRest() {
        val group = SampleCriteria().id.eq(9L)
        val criteria = SampleCriteria().name.containingFolded("sao").withAnyOf(group)
        criteria.price.or().lt(1.0)
        criteria.price.gt(5.0)
        criteria.active.ne(true)
        criteria.orderBy = SampleCriteria.OrderBy.NAME_A_TO_Z

        val without = Criteria.without(criteria, "active", "name", copy = ::copyOf)

        assertFalse(without.name.isSet())
        assertFalse(without.active.isSet())
        assertEquals(listOf(Operator.LT, Operator.GT), without.price.predicates.map { it.operator })
        assertTrue(without.price.disjunctive)
        assertEquals(listOf(group), without.anyOf)
        assertEquals(SampleCriteria.OrderBy.NAME_A_TO_Z, without.orderBy)
        // the criteria itself does not change
        assertTrue(criteria.name.isSet())
        assertTrue(criteria.active.isSet())
    }

    @Test
    fun without_noName_isTheCriteriaItself() {
        val criteria = SampleCriteria()
        assertSame(criteria, Criteria.without(criteria, copy = ::copyOf))
    }

    @Test
    fun without_refusesAnUnknownName_andACopyThatIsNotNewAndEmpty() {
        val criteria = SampleCriteria().name.eq("x")
        assertFailsWith<IllegalArgumentException> { Criteria.without(criteria, "nope", copy = ::copyOf) }
        assertFailsWith<IllegalArgumentException> { Criteria.without(criteria, "id") { it } }
        assertFailsWith<IllegalArgumentException> { Criteria.without(criteria, "id") { SampleCriteria().name.eq("y") } }
    }
}
