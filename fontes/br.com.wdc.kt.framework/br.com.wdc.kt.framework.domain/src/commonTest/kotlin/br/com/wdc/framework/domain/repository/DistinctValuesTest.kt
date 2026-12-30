package br.com.wdc.framework.domain.repository

import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.repository.DistinctValues.Options
import br.com.wdc.framework.domain.repository.DistinctValues.Value
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The rule every backend reads a field's values by. */
class DistinctValuesTest {

    @Test
    fun check_foldsTheText_andRefusesWhatDoesNotHoldTogether() {
        assertEquals("sao paulo", DistinctValues.check(Options.limit(5).withText("  São Paulo ")).text)
        assertEquals("", DistinctValues.check(Options.limit(5).withText("   ")).text)
        assertFailsWith<InvalidRequestException> { DistinctValues.check(Options.limit(0)) }
        assertFailsWith<InvalidRequestException> { DistinctValues.check(Options.limit(DistinctValues.MAX_LIMIT + 1)) }
        assertFailsWith<InvalidRequestException> { DistinctValues.check(Options.limit(1).withLabel("")) }
        assertFailsWith<InvalidRequestException> {
            DistinctValues.check(Options.limit(1).withText("x").withBlank(true))
        }
        assertEquals(DistinctValues.CANDIDATES, DistinctValues.candidates(10))
        assertEquals(20_001, DistinctValues.candidates(20_000))
    }

    @Test
    fun answer_withoutText_isTheBlankThenTheFoldedOrder_numbersByValue() {
        val checked = DistinctValues.check(Options.limit(10))
        val texts = DistinctValues.answer(
            candidates = listOf(Value("Sorocaba", 1), Value(null, 2), Value("são paulo", 3), Value("Santos", 4)),
            checked = checked,
            more = false,
            labelled = false,
        )
        assertEquals(listOf(null, "Santos", "são paulo", "Sorocaba"), texts.values.map { it.value })
        val numbers = DistinctValues.answer(listOf(Value(10L, 1), Value(9L, 1), Value(100L, 1)), checked, false, false)
        assertEquals(listOf<Any?>(9L, 10L, 100L), numbers.values.map { it.value })
    }

    @Test
    fun answer_withText_isTheExactThenTheStartThenAnywhere_cutToTheLimit() {
        val candidates = listOf(
            Value("Campos do Jordão", 1), Value("Jordão Velho", 1), Value("jordao", 1), Value("Jordânia", 1),
            Value("Lins", 1),
        )
        val asked = DistinctValues.check(Options.limit(10).withText("Jordão"))
        val all = DistinctValues.answer(candidates, asked, false, false)
        assertEquals(listOf<Any?>("jordao", "Jordão Velho", "Campos do Jordão"), all.values.map { it.value })
        assertFalse(all.more)
        val short = DistinctValues.check(Options.limit(2).withText("jord"))
        val cut = DistinctValues.answer(candidates, short, false, false)
        assertEquals(2, cut.values.size)
        assertTrue(cut.more)
    }

    @Test
    fun answer_labelled_isByTheLabels_theUnlabelledLast() {
        val checked = DistinctValues.check(Options.limit(10).withBlank(false))
        val answer = DistinctValues.answer(
            listOf(Value(1L, 2, "Zélia"), Value(3L, 1, null), Value(2L, 1, "Ana")), checked, false, true,
        )
        assertEquals(listOf<Any?>(2L, 1L, 3L), answer.values.map { it.value })
    }
}
