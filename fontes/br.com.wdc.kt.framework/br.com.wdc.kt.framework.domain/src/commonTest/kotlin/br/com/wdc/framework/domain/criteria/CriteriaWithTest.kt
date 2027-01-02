package br.com.wdc.framework.domain.criteria

import br.com.wdc.framework.domain.SampleCriteria
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** A field set by its `withXxx(condition)`: each call one condition, the calls on one field holding together. */
class CriteriaWithTest {

    @Test
    fun twoConditionsOnOneField_areTwoRequests_joinedWithAnd() {
        val criteria = SampleCriteria()
            .withPrice { it.ge(10.0) }
            .withPrice { it.lt(20.0) }
        assertEquals(listOf(Operator.GE, Operator.LT), criteria.price.predicates.map { it.operator })
        assertEquals(listOf(10.0, 20.0), criteria.price.predicates.map { it.value })
        assertFalse(criteria.price.disjunctive)
    }

    @Test
    fun theCondition_answersTheCriteria_andTheValuesShortcutStaysBesideIt() {
        val criteria = SampleCriteria()
        assertSame(criteria, criteria.withId { it.gt(1L) })
        assertSame(criteria, criteria.withId(2L))
        assertEquals(listOf(Operator.GT, Operator.EQ), criteria.id.predicates.map { it.operator })
    }

    @Test
    fun orInOneCondition_marksTheWholeField() {
        val criteria = SampleCriteria()
            .withName { it.or().startingWith("cafe") }
            .withName { it.matchingWords("tea") }
        assertTrue(criteria.name.disjunctive)
        assertEquals(listOf(Operator.ILIKE, Operator.WORDS), criteria.name.predicates.map { it.operator })
    }

    @Test
    fun aTestWithNoValue_isAReference_andANullValueAsksForNothing() {
        val criteria = SampleCriteria()
            .withActive(Criterion<SampleCriteria, Boolean>::isNull)
            .withName(null)
            .withId { it.ge(null) }
        assertEquals(listOf(Operator.IS_NULL), criteria.active.predicates.map { it.operator })
        assertFalse(criteria.name.isSet())
        assertFalse(criteria.id.isSet())
        // null is the value's overload: a function type that is not nullable takes none
        assertFalse(SampleCriteria().withName(null).name.isSet())
    }

    @Test
    fun without_keepsBothConditionsOfTheOtherFields() {
        val criteria = SampleCriteria()
            .withPrice { it.ge(10.0) }
            .withPrice { it.lt(20.0) }
            .withName { it.containing("tea") }
        val without = Criteria.without(criteria, "name") { SampleCriteria() }
        assertFalse(without.name.isSet())
        assertEquals(listOf(Operator.GE, Operator.LT), without.price.predicates.map { it.operator })
    }
}
