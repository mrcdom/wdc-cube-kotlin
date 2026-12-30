package br.com.wdc.framework.rest.action

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.Codecs
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.answer
import br.com.wdc.framework.api.server.ApiCall
import br.com.wdc.framework.api.server.ApiContext
import br.com.wdc.framework.api.server.ApiInvoker
import br.com.wdc.framework.api.server.ApiRegistry
import br.com.wdc.framework.api.server.Customers
import br.com.wdc.framework.api.server.DirectTransactions
import br.com.wdc.framework.commons.lang.SortTerm
import br.com.wdc.framework.api.server.ApiDispatcher
import br.com.wdc.framework.api.server.OpenApiWriter
import br.com.wdc.framework.rest.json
import com.google.gson.JsonParser
import br.com.wdc.framework.rest.testing.RestTestServer
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A list's order over REST: a term per value of the query, refused before the implementation when it does not read. */
class ActionSortTest {

    enum class ItemSort { NAME, ID }

    data class ItemSearch(val sort: List<SortTerm<ItemSort>> = emptyList()) : ApiAction<ItemSearch.Outcome> {
        override val contract get() = Contract

        data class Outcome(val items: List<String>, val timing: ApiTiming)

        companion object Contract : ActionContract<ItemSearch, List<String>, Outcome>(
            HttpMethod.GET, "/items", "item", "Finds items",
            answer = answer(Codecs.listOf(Codecs.STRING)), public = true,
        ) {
            private val sort = sortList("sort", ItemSort.entries, 2, "The order, a term each")
            override fun write(request: ActionRequest, action: ItemSearch) { request[sort] = action.sort }
            override fun read(request: ActionRequest) = ItemSearch(request[sort])
            override fun outcome(reply: ApiReply<List<String>>) = Outcome(reply.body, reply.timing)
        }
    }

    private val items = listOf(3L to "b", 1L to "a", 2L to "b")

    /** How many calls reached the implementation. */
    private var ran = 0

    private val registry = ApiRegistry(Customers).apply {
        register(ItemSearch, ::ItemSearchImpl)
    }

    private inner class ItemSearchImpl(context: ApiContext) : ApiCall<ItemSearch, List<String>> {
        override suspend fun run(action: ItemSearch): List<String> {
            ran++
            var order: Comparator<Pair<Long, String>> = Comparator { _, _ -> 0 }
            for (term in action.sort) {
                val byField: Comparator<Pair<Long, String>> =
                    if (term.field == ItemSort.NAME) compareBy { it.second } else compareBy { it.first }
                order = order.then(if (term.descending) byField.reversed() else byField)
            }
            return items.sortedWith(order.thenBy { it.first }).map { "${it.first}${it.second}" }
        }
    }

    private val server = RestTestServer(ApiDispatcher(ApiInvoker(registry) { DirectTransactions }, listOf(ItemSearch)))

    @AfterTest
    fun stop() {
        server.close()
    }

    @Test
    fun theTerms_reachTheImplementation_inOrder() {
        val sorted = server.client().get("/api/items?sort=NAME:desc&sort=ID")
        assertEquals(200, sorted.status, sorted.body)
        assertEquals(listOf("2b", "3b", "1a"), sorted.json().asJsonArray.map { it.asString })
        assertEquals(listOf("1a", "2b", "3b"), server.client().get("/api/items").json().asJsonArray.map { it.asString })
    }

    @Test
    fun anOrderTheFieldsCannotSay_isTheClients_400() {
        val refused = listOf(
            "sort=PRICE", "sort=name", "sort=NAME:up", "sort=", "sort=NAME%3Adesc%3Ax", "sort=%00", "sort=%20NAME",
        )
        for (query in refused + "sort=NAME&sort=ID&sort=NAME") {
            val answer = server.client().get("/api/items?$query")
            assertEquals(400, answer.status, "$query: ${answer.body}")
            assertEquals("api.INVALID_INPUT", answer.json().asJsonObject["code"].asString, query)
        }
        assertEquals(0, ran, "refused before the implementation")
    }

    @Test
    fun theDescription_isAnArrayOfTermsThatMatchTheFields_upToItsCount() {
        val document = JsonParser.parseString(OpenApiWriter(listOf(ItemSearch)).toJson()).asJsonObject
        val get = document["paths"].asJsonObject["/items"].asJsonObject["get"].asJsonObject
        val sort = get["parameters"].asJsonArray.map { it.asJsonObject }.single { it["name"].asString == "sort" }
        val schema = sort["schema"].asJsonObject
        assertEquals("array", schema["type"].asString)
        assertEquals(2, schema["maxItems"].asInt)
        assertEquals("^(NAME|ID)(:(asc|desc))?$", schema["items"].asJsonObject["pattern"].asString)
        assertTrue(!schema["items"].asJsonObject.has("format"))
    }
}
