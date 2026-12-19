package br.com.wdc.framework.api

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.microseconds

class ActionContractTest {

    /** Answers what [answer] says, and keeps the calls. */
    private class FakeTransport(private val answer: (ApiCall) -> ApiAnswer) : ActionTransport {
        val calls = ArrayList<ApiCall>()

        override suspend fun send(call: ApiCall): ApiAnswer {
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
    fun aCodeTheActionDoesNotDeclare_isAMismatch() = runTest {
        val runner = HttpActionRunner(FakeTransport { json(404, """{"code":"order.NOT_FOUND"}""") })
        assertIs<IllegalStateException>(assertFailsWith<RuntimeException> { runner.run(CatalogQuery()) })
    }

    @Test
    fun aFailureWithoutACode_isTheApiErrorOfItsStatus() = runTest {
        // the server's pipeline answered before the action: its per-minute limit, here
        val runner = HttpActionRunner(FakeTransport { json(429, """{"error":"Too many"}""", mapOf("Retry-After" to "30")) })
        val e = assertFailsWith<ApiException> { runner.run(CatalogQuery()) }
        assertEquals(Api.Error.TOO_MANY_REQUESTS, e.error)
        assertEquals(mapOf("seconds" to "30"), e.params)
        val bad = HttpActionRunner(FakeTransport { json(502, "Bad Gateway") })
        assertIs<IllegalStateException>(assertFailsWith<RuntimeException> { bad.run(CatalogQuery()) })
    }

    @Test
    fun anAnswerThatIsNotWhatTheActionDeclares_isTheServersFault() = runTest {
        val runner = HttpActionRunner(FakeTransport { json(200, """{"id":42}""") })
        assertIs<IllegalStateException>(assertFailsWith<RuntimeException> { runner.run(PlaceOrder(OrderStructs.Order("jane", listOf("ball")))) })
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
        assertEquals(1005.microseconds, ApiTiming.serverOf("action;dur=1.005"))
        assertEquals(kotlin.time.Duration.ZERO, ApiTiming.serverOf("db;dur=3"))
    }
}
