package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.Codecs
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.ParamType
import br.com.wdc.framework.api.answer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** Counts one, for anybody, whatever the query says: a public write whose answer is kept. */
private class Tally : ApiAction<Long> {
    override val contract get() = Contract

    companion object Contract : ActionContract<Tally, Long, Long>(
        HttpMethod.POST, "/tallies/{tallyId}", "tally", "Counts one", answer = answer(Codecs.LONG), public = true,
    ) {
        private val tallyId = path("tallyId", ParamType.LONG, "The tally")

        override fun write(request: ActionRequest, action: Tally) {
            request[tallyId] = 1L
        }

        override fun read(request: ActionRequest): Tally {
            request[tallyId]
            return Tally()
        }

        override fun outcome(reply: ApiReply<Long>) = reply.body
    }
}

/** What the dispatcher makes of a request with no web server around it: the path, the ids, the copies of a write. */
class ApiDispatcherTest {

    private var counted = 0L

    private val registry = ApiRegistry({ DirectTransactions }, Customers).apply {
        register(Tally, {
            object : ApiCall<Tally, Long> {
                override suspend fun run(action: Tally) = ++counted
            }
        })
        requireExactly(listOf(Tally))
    }

    private val dispatcher = ApiDispatcher(registry)

    private fun post(
        path: String = "/tallies/1",
        query: Map<String, List<String>> = emptyMap(),
        body: String = "",
        headers: Map<String, String> = mapOf("X-Client-Id" to "c1", "X-Request-Id" to "call-1"),
    ): ApiResponse = runBlocking {
        val request = ApiRequest("POST", path, query, { name -> headers[name] }, body.toByteArray(), "127.0.0.1")
        dispatcher.dispatch(request)
    }

    private val ApiResponse.text get() = String(body)

    @Test
    fun theSameQueryInAnotherOrder_isTheSameCall_butAValueInAnotherOrderIsNot() {
        assertEquals("1", post(query = linkedMapOf("a" to listOf("1", "3"), "b" to listOf("2"))).text)
        // the names in another order, each name's values in the same order: the first answer
        assertEquals("1", post(query = linkedMapOf("b" to listOf("2"), "a" to listOf("1", "3"))).text)
        // a name's values in another order are another call
        assertEquals("2", post(query = linkedMapOf("a" to listOf("3", "1"), "b" to listOf("2"))).text)
    }

    @Test
    fun anEncodedSeparator_isNotTheSeparator() {
        assertEquals("1", post(query = mapOf("a" to listOf("1&b=2"))).text)
        // one name whose value holds `&` is not two names
        assertEquals("2", post(query = linkedMapOf("a" to listOf("1"), "b" to listOf("2"))).text)
    }

    @Test
    fun withoutAUser_theBodyIsPartOfTheCall() {
        assertEquals("1", post(body = """{"login":"jane"}""").text)
        assertEquals("1", post(body = """{"login":"jane"}""").text, "a copy of the same request")
        assertEquals("2", post(body = """{"login":"john"}""").text, "the same ids, another request")
    }

    @Test
    fun anIdLongerThanItsLimit_isRefused_andRunsNothing() {
        val long = "x".repeat(65)
        val request = post(headers = mapOf("X-Client-Id" to "c1", "X-Request-Id" to long))
        assertEquals(400, request.status)
        assertTrue("X-Request-Id is longer than 64" in request.text, request.text)
        val client = post(headers = mapOf("X-Client-Id" to long, "X-Request-Id" to "call-1"))
        assertEquals(400, client.status)
        assertTrue("X-Client-Id is longer than 64" in client.text, client.text)
        assertEquals(0L, counted)
    }

    @Test
    fun aPathNoActionHas_isNotFound_andAMethodItDoesNotTake_isNotAllowed() {
        val missing = post(path = "/nothing")
        assertEquals(404, missing.status)
        assertTrue("api.NOT_FOUND" in missing.text, missing.text)
        val wrong = runBlocking {
            dispatcher.dispatch(ApiRequest("GET", "/tallies/1", emptyMap(), { null }, ByteArray(0), null))
        }
        assertEquals(405, wrong.status)
        assertEquals("POST", wrong.header("Allow"))
        assertEquals("no-store", wrong.header("Cache-Control"))
    }

    @Test
    fun aPathValueBadlyEncoded_isInvalidInput() {
        val answer = post(path = "/tallies/%zz")
        assertEquals(400, answer.status)
        assertTrue("api.INVALID_INPUT" in answer.text, answer.text)
    }
}
