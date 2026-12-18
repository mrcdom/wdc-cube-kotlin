package br.com.wdc.framework.rest.action

import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.commons.serialization.JsonStreamWriter
import br.com.wdc.framework.domain.action.Action
import br.com.wdc.framework.domain.action.ActionAnswer
import br.com.wdc.framework.domain.action.ActionCodec
import br.com.wdc.framework.domain.action.ActionError
import br.com.wdc.framework.domain.action.ActionException
import br.com.wdc.framework.domain.action.ActionInvoker
import br.com.wdc.framework.domain.action.ActionRegistry
import br.com.wdc.framework.domain.action.ActionTransport
import br.com.wdc.framework.domain.action.HttpActionRunner
import br.com.wdc.framework.domain.action.run
import br.com.wdc.framework.domain.doc.ApiDoc
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.exception.UnauthenticatedException
import br.com.wdc.framework.rest.RestApi
import br.com.wdc.framework.rest.security.BearerAuthenticator
import br.com.wdc.framework.rest.security.SimplePrincipal
import br.com.wdc.framework.rest.testing.RestTestServer
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@ApiDoc("An order of a customer")
data class Order(
    @ApiDoc("Who the order is for: always the caller") val customer: String,
    @ApiDoc("The names of the items") val items: List<String>,
)

object OrderCodec : ActionCodec<Order> {
    override fun write(out: ExtensibleObjectOutput, value: Order) {
        out.beginObject()
        out.name("customer").value(value.customer)
        out.name("items")
        ActionCodec.list(ActionCodec.string).write(out, value.items)
        out.endObject()
    }

    override fun read(input: ExtensibleObjectInput): Order {
        var customer: String? = null
        var items: List<String>? = null
        input.beginObject()
        while (input.hasNext()) {
            when (input.nextName()) {
                "customer" -> customer = input.nextString()
                "items" -> items = ActionCodec.list(ActionCodec.string).read(input)
                else -> input.skipValue()
            }
        }
        input.endObject()
        if (customer == null || items == null) throw InvalidRequestException("An order has a customer and items")
        return Order(customer, items)
    }
}

private val EMPTY_ORDER = ActionError("emptyOrder")
private val SOLD_OUT = ActionError("soldOut", status = 409)

private val placeOrder = Action.command<Order, Long>(
    path = "/order/place",
    summary = "Places an order for the caller",
    request = OrderCodec,
    response = ActionCodec.long,
    errors = listOf(EMPTY_ORDER, SOLD_OUT),
)

private val myOrders = Action.query<Unit, List<Order>>(
    path = "/order/mine",
    summary = "The caller's orders",
    request = ActionCodec.unit,
    response = ActionCodec.list(OrderCodec),
)

private val catalog = Action.query<Unit, List<String>>(
    path = "/catalog",
    summary = "The public catalog",
    request = ActionCodec.unit,
    response = ActionCodec.list(ActionCodec.string),
    public = true,
)

private val subscribe = Action.command<String, Unit>(
    path = "/newsletter/subscribe",
    summary = "Subscribes an address to the newsletter",
    request = ActionCodec.string,
    response = ActionCodec.unit,
    public = true,
)

private val ACTIONS = listOf(placeOrder, myOrders, catalog, subscribe)

/** The actions served over HTTP, called by the client runner as a presentation would. */
class ActionRoutesTest {

    private val orders = ArrayList<Order>()
    private var placed = 0
    private val subscribed = ArrayList<String>()

    private val registry = ActionRegistry<String>().apply {
        on(placeOrder) { order ->
            placed++
            if (order.items.isEmpty()) throw ActionException(EMPTY_ORDER, "An order needs an item")
            if ("sold out" in order.items) throw ActionException(SOLD_OUT, "Out of stock")
            orders += order.copy(customer = requireCaller())
            orders.size.toLong()
        }
        on(myOrders) { orders.filter { it.customer == caller } }
        on(catalog) { listOf("coffee maker", "ball") }
        on(subscribe) { address -> subscribed += address }
        requireExactly(ACTIONS)
    }

    private val invoker = ActionInvoker(registry)

    private fun secured() = RestApi {
        security {
            authenticator = BearerAuthenticator { token -> SimplePrincipal(token.removePrefix("user-")).takeIf { token.startsWith("user-") } }
        }
        openApi { title = "Orders" }
        actions(invoker, ACTIONS, tags = listOf("Orders")) { call -> call.principal?.id }
    }

    private val server = RestTestServer(secured())

    @AfterTest
    fun stop() {
        server.close()
    }

    /** The client side over the JDK's HTTP client: the session's token unless public, a new call id unless told. */
    private inner class Transport(var token: String? = null, var requestId: () -> String = { UUID.randomUUID().toString() }) : ActionTransport {
        private val http = HttpClient.newHttpClient()

        override suspend fun post(path: String, body: String, public: Boolean): ActionAnswer {
            val builder = HttpRequest.newBuilder(URI(server.baseUrl + path))
                .header("Content-Type", "application/json")
                .header("X-Request-Id", requestId())
                .POST(HttpRequest.BodyPublishers.ofString(body))
            if (!public) token?.let { builder.header("Authorization", "Bearer $it") }
            val response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
            return ActionAnswer(response.statusCode(), response.body())
        }
    }

    @Test
    fun aClient_runsTheActionsOverHttp_forItsUser() = runBlocking<Unit> {
        val jane = HttpActionRunner(Transport(token = "user-jane"))
        val john = HttpActionRunner(Transport(token = "user-john"))

        assertEquals(1L, jane.run(placeOrder, Order(customer = "john", items = listOf("ball"))))
        assertEquals(listOf(Order("jane", listOf("ball"))), jane.run(myOrders))
        assertEquals(emptyList(), john.run(myOrders), "the order is the caller's, not the one the request names")
    }

    @Test
    fun aPublicAction_runsWithoutASession_andTheOthersNeedOne() = runBlocking<Unit> {
        val nobody = HttpActionRunner(Transport())
        assertEquals(listOf("coffee maker", "ball"), nobody.run(catalog))
        assertFailsWith<UnauthenticatedException> { nobody.run(myOrders) }
    }

    @Test
    fun aDeclaredFailure_reachesTheClientAsTheSameError() = runBlocking<Unit> {
        val jane = HttpActionRunner(Transport(token = "user-jane"))

        val empty = assertFailsWith<ActionException> { jane.run(placeOrder, Order("jane", emptyList())) }
        assertEquals(EMPTY_ORDER, empty.error)
        val soldOut = assertFailsWith<ActionException> { jane.run(placeOrder, Order("jane", listOf("sold out"))) }
        assertEquals(SOLD_OUT, soldOut.error)
        assertEquals("Out of stock", soldOut.message)
    }

    @Test
    fun aDeclaredFailure_isAnsweredWithItsStatusAndCode() {
        val response = server.client().bearer("user-jane").post("/api/action/order/place", """{"customer":"jane","items":["sold out"]}""")
        assertEquals(409, response.status)
        assertEquals("soldOut", response.json().asJsonObject["code"].asString)
        assertEquals("Out of stock", response.json().asJsonObject["error"].asString)
    }

    @Test
    fun aMalformedRequest_isRefused() {
        for (body in listOf("""{"customer":"jane"}""", """{"customer":"jane","items":[1}""", """[]""")) {
            val response = server.client().bearer("user-jane").post("/api/action/order/place", body)
            assertEquals(400, response.status, body)
        }
        assertEquals(0, placed)
    }

    @Test
    fun aCommand_isCarriedOutOncePerCall() = runBlocking<Unit> {
        val transport = Transport(token = "user-jane", requestId = { "the-same-call" })
        val jane = HttpActionRunner(transport)

        assertEquals(1L, jane.run(placeOrder, Order("jane", listOf("ball"))))
        assertEquals(1L, jane.run(placeOrder, Order("jane", listOf("ball"))), "a copy gets the first answer")
        assertEquals(1, placed)

        transport.requestId = { UUID.randomUUID().toString() }
        assertEquals(2L, jane.run(placeOrder, Order("jane", listOf("ball"))))
    }

    @Test
    fun aPublicCommand_isCarriedOutAsItComes_forNobodyTellsItsCopiesApart() = runBlocking<Unit> {
        // a stored answer would go to whoever repeats the ids: a sign-in's token, say
        val anybody = HttpActionRunner(Transport(requestId = { "the-same-call" }))
        anybody.run(subscribe, "jane@example.com")
        anybody.run(subscribe, "jane@example.com")
        assertEquals(listOf("jane@example.com", "jane@example.com"), subscribed)
    }

    @Test
    fun theRoutes_refuseToServeWhatTheInvokerDoesNotDo() {
        val e = assertFailsWith<IllegalStateException> {
            RestApi { actions(invoker, listOf(placeOrder, myOrders)) { call -> call.principal?.id } }
        }
        assertTrue(e.message!!.contains("Not declared"), e.message)
    }

    @Test
    fun withoutSecurity_anActionThatIsNotPublic_isStillRefusedWithoutACaller() {
        RestTestServer(RestApi { actions(invoker, ACTIONS) { call -> call.principal?.id } }).use { open ->
            assertEquals(401, open.client().post("/api/action/order/mine", "{}").status)
            assertEquals(200, open.client().post("/api/action/catalog").status)
        }
    }

    // :: Description

    private fun operation(path: String): JsonObject {
        val document = JsonParser.parseString(server.client().get("/openapi.json").body).asJsonObject
        return document["paths"].asJsonObject[path].asJsonObject["post"].asJsonObject
    }

    @Test
    fun eachAction_isDescribedFromItsDeclaration() {
        val place = operation("/api/action/order/place")
        assertEquals("Places an order for the caller", place["summary"].asString)
        assertEquals("order.place", place["operationId"].asString)
        assertEquals(listOf("Orders"), place["tags"].asJsonArray.map { it.asString })
        assertTrue(place.has("requestBody"))
        assertTrue(place["responses"].asJsonObject["400"].asJsonObject["description"].asString.contains("`emptyOrder`"))
        assertTrue(place["responses"].asJsonObject["409"].asJsonObject["description"].asString.contains("`soldOut`"))
        assertFalse(place.has("security"), "it needs the document's credential")
        assertTrue(place["responses"].asJsonObject.has("401"))

        val publicCatalog = operation("/api/action/catalog")
        assertFalse(publicCatalog.has("requestBody"), "an action that takes nothing has no body")
        assertEquals(0, publicCatalog["security"].asJsonArray.size(), "a public action needs no credential")
        assertFalse(publicCatalog["responses"].asJsonObject.has("401"))

        val done = operation("/api/action/newsletter/subscribe")["responses"].asJsonObject["200"].asJsonObject
        assertEquals("object", done["content"].asJsonObject["application/json"].asJsonObject["schema"].asJsonObject["type"].asString, "what the unit codec writes: {}")
    }

    @Test
    fun theDescribedSchema_namesTheFieldsTheCodecWrites() {
        val document = JsonParser.parseString(server.client().get("/openapi.json").body).asJsonObject
        val schema = document["components"].asJsonObject["schemas"].asJsonObject["Order"].asJsonObject
        val described = schema["properties"].asJsonObject.keySet()

        val out = JsonStreamWriter()
        OrderCodec.write(out, Order("jane", listOf("ball")))
        val written = JsonParser.parseString(out.result()).asJsonObject.keySet()

        assertEquals(written, described)
    }
}
