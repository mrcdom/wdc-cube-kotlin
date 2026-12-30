package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.lang.Coded
import br.com.wdc.framework.commons.lang.SortTerm
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** A list's order and an enum's constant, in each place a presentation meets them: a scope, an event, the address. */
class SortTermsTest {

    init {
        JsonOutputFactory.installCommon()
    }

    enum class ProductSort { NAME, UNIT_PRICE }

    enum class Tab { DETAILS, CUSTOMER_REVIEWS }

    enum class Period(override val code: String) : Coded { DAYS_7("7d"), DAYS_30("30d") }

    private class ListScope : Scope() {
        var sort: List<SortTerm<ProductSort>> by prop(emptyList())
    }

    // :: A scope

    @Test
    fun aScope_writesATerm_asItsFieldAndItsDirection() {
        val scope = ListScope()
        scope.sort = listOf(SortTerm.desc(ProductSort.UNIT_PRICE), SortTerm.asc(ProductSort.NAME))
        val out = JsonOutputFactory.createStringOutput()
        scope.write("v:1", out.output, null) { _, _ -> "c:2" }
        assertEquals(
            """{"#":"v:1","sort":[{"field":"UNIT_PRICE","descending":true},{"field":"NAME","descending":false}]}""",
            out.resultString(),
        )
    }

    // :: An event

    private val sort = FormParam.asSort<ProductSort>("p.sort")

    @Test
    fun anEvent_readsTheTermsByName_andNoneIsNoTerms() {
        assertEquals(
            listOf(SortTerm.desc(ProductSort.UNIT_PRICE), SortTerm.asc(ProductSort.NAME)),
            sort.read(mapOf("p.sort" to "UNIT_PRICE:desc,NAME")),
        )
        assertEquals(emptyList(), sort.read(emptyMap()))
        assertEquals(emptyList(), sort.read(mapOf("p.sort" to null)))
        assertEquals(emptyList(), sort.read(mapOf("p.sort" to "")))
    }

    @Test
    fun aTermAnEventCannotSay_isTheClients() {
        val tooMany = List(FormParam.MAX_SORT_TERMS + 1) { "NAME" }.joinToString(",")
        for (value in listOf("PRICE", "name", "NAME:up", "NAME,", ",NAME", "NAME:desc:x", tooMany, 7)) {
            assertFailsWith<ClientInputException>("$value") { sort.read(mapOf("p.sort" to value)) }
        }
    }

    // :: The address

    @Test
    fun anAddress_writesAConstantByItsCode_andReadsItBack() {
        val intent = CubeIntent()
        intent.setParameter("pd-tab", Tab.CUSTOMER_REVIEWS)
        intent.setParameter("rp-period", Period.DAYS_7)
        assertEquals("pd-tab=customerReviews&rp-period=7d", intent.queryString)
        assertEquals(Tab.CUSTOMER_REVIEWS, intent.getParameterAsEnum<Tab>("pd-tab", Tab.DETAILS))
        assertEquals(Period.DAYS_7, intent.getParameterAsEnum<Period>("rp-period"))
        intent.setParameter("pd-tab", null as Tab?)
        assertEquals("rp-period=7d", intent.queryString, "none takes the parameter away")
    }

    @Test
    fun aCodeNoConstantHas_isTheDefault() {
        val intent = CubeIntent.parse("product?pd-tab=CUSTOMER_REVIEWS&rp-period=DAYS_7")
        assertEquals(Tab.DETAILS, intent.getParameterAsEnum<Tab>("pd-tab", Tab.DETAILS))
        assertNull(intent.getParameterAsEnum<Period>("rp-period"))
        assertNull(intent.getParameterAsEnum<Period>("absent"))
    }

    @Test
    fun anAddress_writesAnOrderByItsTermsCodes_andReadsItBack() {
        val intent = CubeIntent()
        intent.setSortParameter("ls-sort", listOf(SortTerm.desc(ProductSort.UNIT_PRICE), SortTerm.asc(ProductSort.NAME)))
        assertEquals("ls-sort=unitPrice%3Adesc%2Cname", intent.queryString)
        val back = CubeIntent.parse("list?" + intent.queryString)
        assertEquals(
            listOf(SortTerm.desc(ProductSort.UNIT_PRICE), SortTerm.asc(ProductSort.NAME)),
            back.getParameterAsSort<ProductSort>("ls-sort", 3),
        )
        intent.setSortParameter("ls-sort", emptyList())
        assertEquals("", intent.queryString, "no terms take the parameter away")
    }

    @Test
    fun whatAnAddressSaysOfAnOrder_thatDoesNotRead_isDropped() {
        val intent = CubeIntent.parse("list?ls-sort=price,unitPrice:up,name:desc,name,UNIT_PRICE,unitPrice,,")
        // the user's to type: what does not read, and a field a second time, go; at most the count stays
        assertEquals(
            listOf(SortTerm.desc(ProductSort.NAME), SortTerm.asc(ProductSort.UNIT_PRICE)),
            intent.getParameterAsSort<ProductSort>("ls-sort", 3),
        )
        assertEquals(listOf(SortTerm.desc(ProductSort.NAME)), intent.getParameterAsSort<ProductSort>("ls-sort", 1))
        assertEquals(emptyList(), intent.getParameterAsSort<ProductSort>("absent", 3))
    }
}
