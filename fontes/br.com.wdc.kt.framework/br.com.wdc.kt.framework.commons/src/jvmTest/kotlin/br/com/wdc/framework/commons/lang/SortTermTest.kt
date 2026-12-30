package br.com.wdc.framework.commons.lang

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A term of a list's order: how it is written in each place it travels, and from one layer's fields to another's. */
class SortTermTest {

    /** The fields of the contract. */
    enum class ProductSort { NAME, UNIT_PRICE }

    /** The criteria's, with the same names and one more. */
    enum class CriteriaField { NAME, UNIT_PRICE, STOCK }

    /** A criteria's that lacks one. */
    enum class Fewer { NAME }

    /** A period whose codes are its own. */
    enum class Period(override val code: String) : Coded { DAYS_7("7d"), DAYS_30("30d") }

    private val fields = ProductSort.entries

    @Test
    fun aTerm_goesByName_inARequest_andByCode_inAnAddress() {
        assertEquals("UNIT_PRICE:desc", SortTerm.desc(ProductSort.UNIT_PRICE).wire)
        assertEquals("NAME", SortTerm.asc(ProductSort.NAME).wire)
        assertEquals("unitPrice:desc", SortTerm.desc(ProductSort.UNIT_PRICE).code)
        assertEquals("name", SortTerm(ProductSort.NAME).code)
    }

    @Test
    fun aTerm_reads_withTheDirectionAscendingWhenAbsent() {
        assertEquals(SortTerm.asc(ProductSort.NAME), SortTerm.ofWire("NAME", fields))
        assertEquals(SortTerm.asc(ProductSort.NAME), SortTerm.ofWire("NAME:asc", fields))
        assertEquals(SortTerm.desc(ProductSort.UNIT_PRICE), SortTerm.ofWire("UNIT_PRICE:desc", fields))
        assertEquals(SortTerm.desc(ProductSort.UNIT_PRICE), SortTerm.ofCode("unitPrice:desc", fields))
        assertEquals(SortTerm.desc(ProductSort.UNIT_PRICE), SortTerm.ofCode(" unitPrice:desc ", fields))
    }

    @Test
    fun whatSaysNoTerm_readsAsNone() {
        for (text in listOf(
                null, "", "PRICE", "name", "NAME:", "NAME:up", "NAME:DESC", ":desc", "NAME:desc:x",
                // the spaces around a term: the caller that reads typed input trims them first
                " NAME", "NAME:desc ", "\tNAME",
            )) {
            assertNull(SortTerm.ofWire(text, fields), "$text")
        }
        // the address goes by code, not by name
        assertNull(SortTerm.ofCode("UNIT_PRICE", fields))
    }

    @Test
    fun theTerms_goToAnotherEnum_byName() {
        val terms = listOf(SortTerm.desc(ProductSort.UNIT_PRICE), SortTerm.asc(ProductSort.NAME))
        assertEquals(
            listOf(SortTerm.desc(CriteriaField.UNIT_PRICE), SortTerm.asc(CriteriaField.NAME)),
            terms.asFieldsOf<CriteriaField>(),
        )
    }

    @Test
    fun aNameTheOtherEnumLacks_isTheApplicationsMistake() {
        val missing = assertFailsWith<IllegalStateException> {
            listOf(SortTerm.asc(ProductSort.UNIT_PRICE)).asFieldsOf<Fewer>()
        }
        assertTrue(missing.message!!.contains("Fewer has no UNIT_PRICE"), missing.message)
    }

    @Test
    fun aCode_isTheNameInLowerCamelCase_orTheEnumsOwn() {
        assertEquals("unitPrice", Coded.codeOf(ProductSort.UNIT_PRICE))
        assertEquals("name", Coded.codeOf(ProductSort.NAME))
        assertEquals("days7", Coded.lowerCamel("DAYS_7"))
        assertEquals("alreadyCamel", Coded.lowerCamel("alreadyCamel"))
        assertEquals("7d", Coded.codeOf(Period.DAYS_7))
        assertEquals(Period.DAYS_30, Coded.of(Period.entries, " 30d "))
        assertNull(Coded.of(Period.entries, "DAYS_30"), "a Coded enum goes by its codes alone")
        assertNull(Coded.of(fields, null))
    }
}
