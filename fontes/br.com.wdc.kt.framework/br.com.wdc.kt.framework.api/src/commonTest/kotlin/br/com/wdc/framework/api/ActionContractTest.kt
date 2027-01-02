package br.com.wdc.framework.api

import br.com.wdc.framework.api.sample.CatalogQuery
import br.com.wdc.framework.api.sample.LogoQuery
import br.com.wdc.framework.api.sample.ORDER_CONTRACTS
import br.com.wdc.framework.api.sample.OrderForget
import br.com.wdc.framework.api.sample.OrderQuery
import br.com.wdc.framework.api.sample.OrderStructs
import br.com.wdc.framework.api.sample.OrdersQuery
import br.com.wdc.framework.api.sample.PlaceOrder
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.nanoseconds

class ActionContractTest {

    /** Answers what [answer] says, and keeps the calls. */
    private class FakeTransport(private val answer: (ActionCall) -> ApiAnswer) : ActionTransport {
        val calls = ArrayList<ActionCall>()

        override suspend fun send(call: ActionCall): ApiAnswer {
            calls += call
            return answer(call)
        }
    }

    private fun json(status: Int, body: String, headers: Map<String, String> = emptyMap()) = ApiAnswer(status, body.encodeToByteArray(), headers)

    @Test
    fun theErrorCode_isTheSubjectAndTheName() {
        assertEquals("order.SOLD_OUT", OrderStructs.Error.SOLD_OUT.code)
        assertEquals("api.SESSION_EXPIRED", Api.Error.SESSION_EXPIRED.code)
        assertEquals(401, Api.Error.SESSION_EXPIRED.status)
    }

    @Test
    fun everyContract_isSound() {
        ORDER_CONTRACTS.forEach { it.validate() }
    }

    @Test
    fun anUnsoundContract_saysWhy() {
        val noVariable = object : ActionContract<OrderQuery, OrderStructs.Order, OrderQuery.Outcome>(
            HttpMethod.GET, "/orders/{id}", "order", "x", answer(OrderStructs.Order),
        ) {
            override fun write(request: ActionRequest, action: OrderQuery) {}
            override fun read(request: ActionRequest) = OrderQuery(1)
            override fun outcome(reply: ApiReply<OrderStructs.Order>) = OrderQuery.Outcome(reply.body, reply.timing)
        }
        assertTrue(assertFailsWith<IllegalArgumentException> { noVariable.validate() }.message!!.contains("path parameters"))
    }

    @Test
    fun theRunner_sendsTheRouteTheQueryAndTheBody() = runTest {
        val transport = FakeTransport { call ->
            when (call.method) {
                HttpMethod.POST -> json(200, "7")
                else -> json(200, "[]")
            }
        }
        val runner = HttpActionRunner(transport)
        assertEquals(7L, runner.run(PlaceOrder(OrderStructs.Order("jane", listOf("ball")))).orderId)
        runner.run(OrdersQuery(item = "a ball & a cup", ids = listOf(1, 2)))
        runner.run(OrdersQuery())

        val (place, filtered, all) = transport.calls
        assertEquals("/api/orders", place.uri)
        assertEquals("""{"customer":"jane","items":["ball"]}""", place.body)
        assertEquals("/api/orders/mine?item=a%20ball%20%26%20a%20cup&id=1&id=2", filtered.uri)
        assertNull(filtered.body, "a GET has no body")
        assertEquals("/api/orders/mine", all.uri, "an absent value is not sent")
    }

    @Test
    fun theRunner_readsBytesAndNoBody() = runTest {
        val runner = HttpActionRunner(FakeTransport { call ->
            if (call.acceptsBytes) ApiAnswer(200, byteArrayOf(1, 2, 3)) else ApiAnswer(204, ByteArray(0))
        })
        assertContentEquals(byteArrayOf(1, 2, 3), runner.run(LogoQuery()).image)
        runner.run(OrderForget(1))
    }

    @Test
    fun theOutcome_carriesTheServersTime() = runTest {
        val runner = HttpActionRunner(FakeTransport { json(200, "[]", mapOf("Server-Timing" to "action;dur=12.345, total;dur=20")) })
        val timing = runner.run(CatalogQuery()).timing
        assertEquals(12_345.microseconds, timing.server)
        assertTrue(timing.total >= kotlin.time.Duration.ZERO)
    }

    @Test
    fun aDeclaredFailure_isThrownAgainAsItself() = runTest {
        val runner = HttpActionRunner(FakeTransport {
            json(409, """{"code":"order.SOLD_OUT","message":"No balls left","params":{"item":"ball"}}""")
        })
        val e = assertFailsWith<ApiException> { runner.run(PlaceOrder(OrderStructs.Order("jane", listOf("ball")))) }
        assertEquals(OrderStructs.Error.SOLD_OUT, e.error)
        assertEquals("No balls left", e.message)
        assertEquals(mapOf("item" to "ball"), e.params)
    }

    @Test
    fun anApiFailure_needsNoDeclaring() = runTest {
        val runner = HttpActionRunner(FakeTransport { json(401, """{"code":"api.SESSION_EXPIRED"}""") })
        assertEquals(Api.Error.SESSION_EXPIRED, assertFailsWith<ApiException> { runner.run(CatalogQuery()) }.error)
    }

    @Test
    fun aCodeTheActionDoesNotDeclare_isTheServersMistake() = runTest {
        val runner = HttpActionRunner(FakeTransport { json(404, """{"code":"order.NOT_FOUND","message":"No such order"}""") })
        val e = assertFailsWith<ApiException> { runner.run(CatalogQuery()) }
        assertEquals(Api.Error.INTERNAL, e.error)
        assertTrue("order.NOT_FOUND" in e.message!! && "No such order" in e.message!!, "what came is kept for the log: ${e.message}")
        val unknown = HttpActionRunner(FakeTransport { json(400, """{"code":"nobody.KNOWS"}""") })
        assertEquals(Api.Error.INTERNAL, assertFailsWith<ApiException> { unknown.run(CatalogQuery()) }.error)
    }

    @Test
    fun aFailureWithoutACode_isTheApiErrorOfItsStatus() = runTest {
        // something before the action answered without the API's body: a proxy's limit, here
        val runner = HttpActionRunner(FakeTransport { json(429, """{"error":"Too many"}""", mapOf("Retry-After" to "30")) })
        val e = assertFailsWith<ApiException> { runner.run(CatalogQuery()) }
        assertEquals(Api.Error.TOO_MANY_REQUESTS, e.error)
        assertEquals(mapOf("seconds" to "30"), e.params)
    }

    @Test
    fun aRetryAfterThatIsNotANumberOfSeconds_namesNoWait() = runTest {
        for (header in listOf("Wed, 21 Oct 2099 07:28:00 GMT", "1.5", "-3", "1234567890")) {
            val runner = HttpActionRunner(FakeTransport { json(429, """{"error":"Too many"}""", mapOf("Retry-After" to header)) })
            val e = assertFailsWith<ApiException> { runner.run(CatalogQuery()) }
            assertEquals(Api.Error.TOO_MANY_REQUESTS, e.error, header)
            assertEquals(emptyMap(), e.params, header)
        }
    }

    @Test
    fun aFailureWithoutACode_ofNoApiErrorStatus_isAGatewaysOrTheServersMistake() = runTest {
        for (status in listOf(502, 504)) {
            val gateway = HttpActionRunner(FakeTransport { json(status, "<html>Bad Gateway</html>") })
            assertEquals(Api.Error.UNAVAILABLE, assertFailsWith<ApiException> { gateway.run(CatalogQuery()) }.error, "$status")
        }
        // a 409 without a code is a copy of a write still running, as the framework's pipeline says with one
        val copy = HttpActionRunner(FakeTransport { json(409, """{"error":"refused"}""") })
        assertEquals(Api.Error.IN_PROGRESS, assertFailsWith<ApiException> { copy.run(CatalogQuery()) }.error)
        // a body too large, from a proxy before the server: of no Api.Error status
        val tooLarge = HttpActionRunner(FakeTransport { json(413, """{"error":"refused"}""") })
        assertEquals(Api.Error.INTERNAL, assertFailsWith<ApiException> { tooLarge.run(CatalogQuery()) }.error)
        val teapot = HttpActionRunner(FakeTransport { json(418, "") })
        assertEquals(Api.Error.INTERNAL, assertFailsWith<ApiException> { teapot.run(CatalogQuery()) }.error)
    }

    @Test
    fun anAnswerThatIsNotWhatTheActionDeclares_isTheServersFault() = runTest {
        val runner = HttpActionRunner(FakeTransport { json(200, """{"id":42}""") })
        assertIs<IllegalStateException>(assertFailsWith<RuntimeException> { runner.run(PlaceOrder(OrderStructs.Order("jane", listOf("ball")))) })
    }

    @Test
    fun aQueryParameterOfOneValue_givenTwice_isRefused_notGuessedAt() {
        val twice = ActionRequest().apply { queryValue("item", "pen"); queryValue("item", "ink") }
        val refused = assertFailsWith<ApiException> { OrdersQuery.read(twice) }
        assertEquals(Api.Error.INVALID_INPUT, refused.error)
        assertEquals("item takes one value, and got 2", refused.message)
        val list = ActionRequest().apply { queryValue("id", "1"); queryValue("id", "2") }
        assertEquals(listOf(1L, 2L), OrdersQuery.read(list).ids, "a list parameter takes them all")
    }

    @Test
    fun aNumber_isReadWithoutTheSpacesAroundIt() {
        val spaced = ActionRequest().apply { queryValue("id", " 1"); queryValue("id", "2 ") }
        assertEquals(listOf(1L, 2L), OrdersQuery.read(spaced).ids)
        val inPath = ActionRequest().apply { pathValue("orderId", " 42 ") }
        assertEquals(42L, OrderQuery.read(inPath).orderId)
    }

    @Test
    fun aRequestTheContractCannotRead_isInvalidInput() {
        val request = ActionRequest().apply { pathValue("orderId", "forty-two") }
        assertEquals(Api.Error.INVALID_INPUT, assertFailsWith<ApiException> { OrderQuery.read(request) }.error)
        val noBody = ActionRequest()
        assertEquals(Api.Error.INVALID_INPUT, assertFailsWith<ApiException> { PlaceOrder.read(noBody) }.error)
        val badBody = ActionRequest().apply { bodyJson = """{"customer":"jane"}""" }
        assertEquals(Api.Error.INVALID_INPUT, assertFailsWith<ApiException> { PlaceOrder.read(badBody) }.error)
    }

    @Test
    fun theServerTiming_roundTrips() {
        assertEquals("action;dur=1.005", ApiTiming.serverTimingOf(1005.microseconds))
        assertEquals("action;dur=2.000", ApiTiming.serverTimingOf(1_999_500.nanoseconds), "rounded to the microsecond")
        assertEquals("action;dur=1.999", ApiTiming.serverTimingOf(1_999_499.nanoseconds))
        assertEquals(1005.microseconds, ApiTiming.serverOf("action;dur=1.005"))
        assertEquals(kotlin.time.Duration.ZERO, ApiTiming.serverOf("db;dur=3"))
    }
}
