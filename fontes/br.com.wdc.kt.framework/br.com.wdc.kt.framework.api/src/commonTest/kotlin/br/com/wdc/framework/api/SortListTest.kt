package br.com.wdc.framework.api

import br.com.wdc.framework.commons.lang.SortTerm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A list's order as a query parameter: a term each, by the contract's fields, up to a count. */
class SortListTest {

    enum class ItemSort { NAME, ID }

    data class ItemSearch(val sort: List<SortTerm<ItemSort>> = emptyList()) : ApiAction<ItemSearch.Outcome> {
        override val contract get() = Contract

        data class Outcome(val items: List<String>, val timing: ApiTiming)

        companion object Contract : ActionContract<ItemSearch, List<String>, Outcome>(
            HttpMethod.GET, "/items", "item", "Finds items", answer = answer(Codecs.listOf(Codecs.STRING)),
        ) {
            val sort = sortList("sort", ItemSort.entries, 2, "The order")
            val tag = queryList("tag", ParamType.STRING, "The tags")
            override fun write(request: ActionRequest, action: ItemSearch) { request[sort] = action.sort }
            override fun read(request: ActionRequest) = ItemSearch(request[sort])
            override fun outcome(reply: ApiReply<List<String>>) = Outcome(reply.body, reply.timing)
        }
    }

    private fun requestOf(vararg values: String) = ActionRequest().apply { values.forEach { queryValue("sort", it) } }

    @Test
    fun theTerms_goOncePerTerm_andComeBack() {
        val action = ItemSearch(listOf(SortTerm.desc(ItemSort.NAME), SortTerm.asc(ItemSort.ID)))
        val request = ActionRequest().also { ItemSearch.write(it, action) }
        assertEquals("/items?sort=NAME%3Adesc&sort=ID", request.uri("/items"))
        assertEquals(action, ItemSearch.read(request))
        assertEquals(ItemSearch(), ItemSearch.read(ActionRequest()), "none is no terms")
        assertEquals(ItemSearch(listOf(SortTerm.asc(ItemSort.ID))), ItemSearch.read(requestOf("ID:asc")))
    }

    @Test
    fun whatTheFieldsCannotSay_isInvalidInput() {
        val refusals = listOf(
            listOf("PRICE"), listOf("name"), listOf("NAME:up"), listOf(""), listOf(" NAME"), listOf("NAME", "ID", "NAME"),
        )
        for (refused in refusals) {
            val request = requestOf(*refused.toTypedArray())
            val failure = assertFailsWith<ApiException>("$refused") { ItemSearch.read(request) }
            assertEquals(Api.Error.INVALID_INPUT, failure.error, "$refused")
        }
        val tooMany = assertFailsWith<ApiException> { ItemSearch.read(requestOf("NAME", "ID", "NAME:desc")) }
        assertEquals("sort takes at most 2 values: 3", tooMany.message)
        val unknown = assertFailsWith<ApiException> { ItemSearch.read(requestOf("PRICE")) }
        assertTrue(unknown.message!!.contains("^(NAME|ID)(:(asc|desc))?$"), unknown.message)
    }

    @Test
    fun theParameter_saysItsCountAndWhatATermMatches() {
        assertEquals(2, ItemSearch.sort.maxItems)
        assertEquals("^(NAME|ID)(:(asc|desc))?$", ItemSearch.sort.type.pattern)
        assertEquals(null, ItemSearch.tag.maxItems)
    }

    @Test
    fun aCount_isForAList_ofOneValueAtLeast() {
        assertFailsWith<IllegalArgumentException> { ItemSearch.tag.upTo(0) }
        val single = object : ActionContract<ItemSearch, List<String>, ItemSearch.Outcome>(
            HttpMethod.GET, "/one", "item", "One", answer = answer(Codecs.listOf(Codecs.STRING)),
        ) {
            val name = query("name", ParamType.STRING, "A name")
            override fun write(request: ActionRequest, action: ItemSearch) {}
            override fun read(request: ActionRequest) = ItemSearch()
            override fun outcome(reply: ApiReply<List<String>>) = ItemSearch.Outcome(reply.body, reply.timing)
        }
        assertFailsWith<IllegalArgumentException> { single.name.upTo(3) }
    }
}
