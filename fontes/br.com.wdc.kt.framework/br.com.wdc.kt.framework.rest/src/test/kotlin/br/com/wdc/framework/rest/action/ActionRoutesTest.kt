package br.com.wdc.framework.rest.action

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiAnswer
import br.com.wdc.framework.api.ActionCall
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.ActionTransport
import br.com.wdc.framework.api.HttpActionRunner
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.sample.CatalogQuery
import br.com.wdc.framework.api.sample.LogoQuery
import br.com.wdc.framework.api.sample.ORDER_CONTRACTS
import br.com.wdc.framework.api.sample.OrderForget
import br.com.wdc.framework.api.sample.OrderQuery
import br.com.wdc.framework.api.sample.OrderStructs
import br.com.wdc.framework.api.sample.OrdersQuery
import br.com.wdc.framework.api.sample.PlaceOrder
import br.com.wdc.framework.api.server.ApiLocales
import br.com.wdc.framework.api.server.Failing
import br.com.wdc.framework.api.server.LocalActionRunner
import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.rest.RestApi
import br.com.wdc.framework.rest.security.BearerAuthenticator
import br.com.wdc.framework.rest.security.SimplePrincipal
import br.com.wdc.framework.rest.RestResponse
import br.com.wdc.framework.rest.testing.RestTestServer
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.math.round
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ActionRoutesTest {

    private val shop = Shop()

    private fun secured(shop: Shop = this.shop) = RestApi {
        security {
            authenticator = BearerAuthenticator { token ->
                SimplePrincipal(token.removePrefix("user-")).takeIf { token.startsWith("user-") }
            }
        }
        openApi { title = "Shop" }
        actions(shop.invoker, ORDER_CONTRACTS) { call -> call.principal?.id }
    }

    private val server = RestTestServer(secured())

    @AfterTest
    fun stop() {
        server.close()
    }

    /**
     * The client side over the JDK's HTTP client: the session's token unless public, a new call id on a write unless
     * told.
     */
    private inner class Transport(
        var token: String? = null,
        var requestId: () -> String = { UUID.randomUUID().toString() },
        private val at: RestTestServer = server,
    ) : ActionTransport {
        private val http = HttpClient.newHttpClient()

        override suspend fun send(call: ActionCall): ApiAnswer {
            val builder = HttpRequest.newBuilder(URI(at.baseUrl + call.uri))
                .header("Accept", if (call.acceptsBytes) "application/octet-stream" else "application/json")
            if (call.method.isWrite) builder.header("X-Request-Id", requestId())
            if (!call.public) token?.let { builder.header("Authorization", "Bearer $it") }
            call.locale.language?.let { builder.header("Accept-Language", it) }
            call.locale.timeZone?.let { builder.header(Api.TIME_ZONE_HEADER, it) }
            val body = call.body?.let { HttpRequest.BodyPublishers.ofString(it) } ?: HttpRequest.BodyPublishers.noBody()
            if (call.body != null) builder.header("Content-Type", "application/json")
            builder.method(call.method.name, body)
            val response = http.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray())
            return ApiAnswer(
                response.statusCode(),
                response.body(),
                response.headers().map().mapValues { it.value.first() },
            )
        }
    }

    private val ball = OrderStructs.Order("john", listOf("ball"))

    // :: The client's language and time zone

    private fun telling(token: String?, told: ClientLocale) =
        HttpActionRunner(Transport(token = token), locale = { told })

    @Test
    fun theClientsLanguageAndZone_reachTheContext_overRestAndLocally() = runBlocking<Unit> {
        val clock = object : kotlin.time.Clock {
            override fun now() = kotlin.time.Instant.parse("2026-12-26T01:30:00Z")
        }
        shop.invoker.locales = ApiLocales.of("en-US", "pt-BR").withClock(clock)
        val told = ClientLocale("pt-BR,pt;q=0.9,en;q=0.8", "America/Sao_Paulo")
        val jane = telling("user-jane", told)
        jane.run(PlaceOrder(ball))

        jane.run(OrderQuery(1))
        val overRest = assertNotNull(shop.lastContext)
        assertEquals(ClientLocale("pt-BR", "America/Sao_Paulo"), overRest.locale, "what the server made of it")
        assertEquals(TimeZone.of("America/Sao_Paulo"), overRest.zone)

        LocalActionRunner(shop.invoker, locale = { told }) { "jane" }.run(OrderQuery(1))
        val local = assertNotNull(shop.lastContext)
        assertEquals("pt-BR", local.language)
        assertEquals(TimeZone.of("America/Sao_Paulo"), local.zone)
        assertEquals(LocalDate(2026, 12, 25), local.today(), "the day in the client's zone, not in UTC")
    }

    @Test
    fun theApplicationsClock_isTheContextsInTheProcess_inTheCallsZone() = runBlocking<Unit> {
        val moment = kotlin.time.Instant.parse("2026-12-31T23:30:00Z")
        val fixed = object : kotlin.time.Clock {
            override fun now() = moment
        }
        val told = ClientLocale(null, "Asia/Tokyo")

        LocalActionRunner(shop.invoker, locale = { told }, clock = { fixed }) { "jane" }.run(CatalogQuery())
        val local = assertNotNull(shop.lastContext)
        assertEquals(moment, local.clock.now(), "the application's moment")
        assertEquals(TimeZone.of("Asia/Tokyo"), local.zone, "in the call's zone")
        assertEquals(LocalDate(2027, 1, 1), local.today())

        LocalActionRunner(shop.invoker, locale = { told }) { "jane" }.run(CatalogQuery())
        assertNotEquals(moment, assertNotNull(shop.lastContext).clock.now(), "no clock given: the server's")

        telling(null, told).run(CatalogQuery())
        assertNotEquals(moment, assertNotNull(shop.lastContext).clock.now(), "over REST: the server's, always")
    }

    @Test
    fun aLanguageTheServerDoesNotSpeak_isItsBaseOrTheDefault() = runBlocking<Unit> {
        shop.invoker.locales = ApiLocales.of("en-US", "pt-BR")

        telling(null, ClientLocale("pt-PT", null)).run(CatalogQuery())
        assertEquals("pt-BR", shop.lastContext?.language, "the base language")

        telling(null, ClientLocale("fr-FR, de;q=0.5", null)).run(CatalogQuery())
        assertEquals("en-US", shop.lastContext?.language, "the server's default")
    }

    @Test
    fun withNothingTold_theServersDefaultsApply() = runBlocking<Unit> {
        val zone = TimeZone.of("Asia/Tokyo")
        shop.invoker.locales = ApiLocales.of("en-US", "pt-BR").withTimeZone(zone)

        HttpActionRunner(Transport()).run(CatalogQuery())
        assertEquals("en-US", shop.lastContext?.language)
        assertEquals(zone, shop.lastContext?.zone)

        telling(null, ClientLocale(null, "Not/AZone")).run(CatalogQuery())
        assertEquals(zone, shop.lastContext?.zone, "a zone that is none")
    }

    @Test
    fun aPublicCallWithoutASession_getsTheRequestsValues() = runBlocking<Unit> {
        shop.invoker.locales = ApiLocales.of("en-US", "pt-BR")

        telling(null, ClientLocale("pt-BR", "Europe/Lisbon")).run(CatalogQuery())
        val context = assertNotNull(shop.lastContext)
        assertNull(context.caller)
        assertEquals("pt-BR", context.language)
        assertEquals(TimeZone.of("Europe/Lisbon"), context.zone)
    }

    @Test
    fun aFixedClock_isTheContextsInTheClientsZone() = runBlocking<Unit> {
        val clock = object : kotlin.time.Clock {
            override fun now() = kotlin.time.Instant.parse("2026-12-31T23:30:00Z")
        }
        shop.invoker.locales = ApiLocales.of("en-US").withClock(clock)

        telling(null, ClientLocale(null, "Asia/Tokyo")).run(CatalogQuery())
        assertEquals(LocalDate(2027, 1, 1), shop.lastContext?.today())
        telling(null, ClientLocale(null, "America/Sao_Paulo")).run(CatalogQuery())
        assertEquals(LocalDate(2026, 12, 31), shop.lastContext?.today())
    }

    @Test
    fun aPublicAction_readsNoToken_soOneThatCannotBeResolvedDoesNotFailIt() {
        // the token's resolution fails (its database out, say): a public action never asks for it
        val api = RestApi {
            security {
                authenticator = BearerAuthenticator { _ ->
                    throw IllegalStateException("the sessions are out of reach")
                }
            }
            actions(shop.invoker, ORDER_CONTRACTS) { call -> call.principal?.id }
        }
        RestTestServer(api).use { server ->
            fun get(path: String) = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI(server.baseUrl + path))
                    .header("Authorization", "Bearer user-jane")
                    .GET()
                    .build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(200, get("/api/catalog").statusCode(), "public: run as anonymous, whatever the call carries")
            assertTrue(get("/api/orders/1").statusCode() >= 500, "not public: its token is read, and that fails")
        }
    }

    @Test
    fun aClient_runsTheActionsOverRest_forItsUser() = runBlocking<Unit> {
        val jane = HttpActionRunner(Transport(token = "user-jane"))
        val john = HttpActionRunner(Transport(token = "user-john"))

        assertEquals(1L, jane.run(PlaceOrder(ball)).orderId)
        assertEquals(
            "jane",
            jane.run(OrderQuery(1)).order.customer,
            "the order is the caller's, not the one the request names",
        )
        assertEquals(listOf("ball"), jane.run(OrdersQuery(item = "ball", ids = listOf(1))).orders.single().items)
        assertEquals(OrderStructs.Error.NOT_FOUND, assertFailsWith<ApiException> { john.run(OrderQuery(1)) }.error)
        jane.run(OrderForget(1))
        assertTrue(shop.orders.isEmpty())
    }

    @Test
    fun eachAction_isAtItsMethodAndRoute() {
        val client = server.client().bearer("user-jane")
        assertEquals(200, client.post("/api/orders", """{"customer":"jane","items":["ball"]}""").status)
        assertEquals(200, client.get("/api/orders/1").status)
        assertEquals(200, client.get("/api/orders/mine?id=1&id=2").status, "a fixed segment wins over a variable")
        assertEquals(204, client.delete("/api/orders/1").status)
        assertEquals(200, server.client().get("/api/catalog").status)
    }

    @Test
    fun aPublicAction_runsWithoutASession_andTheOthersAnswerSessionExpired() = runBlocking<Unit> {
        val nobody = HttpActionRunner(Transport())
        assertEquals(listOf("coffee maker", "ball"), nobody.run(CatalogQuery()).items)
        assertContentEquals(byteArrayOf(1, 2, 3), nobody.run(LogoQuery()).image)
        assertEquals(Api.Error.SESSION_EXPIRED, assertFailsWith<ApiException> { nobody.run(OrdersQuery()) }.error)

        val response = server.client().get("/api/orders/mine")
        assertEquals(401, response.status)
        assertEquals("api.SESSION_EXPIRED", response.json().asJsonObject["code"].asString)
    }

    @Test
    fun aFailure_isAnsweredWithItsStatusCodeAndParams() {
        val response = server.client().bearer("user-jane")
            .post("/api/orders", """{"customer":"jane","items":["sold out"]}""")
        assertEquals(409, response.status)
        val body = response.json().asJsonObject
        assertEquals("order.SOLD_OUT", body["code"].asString)
        assertEquals("No balls left", body["message"].asString)
        assertEquals("ball", body["params"].asJsonObject["item"].asString)
    }

    @Test
    fun aDeclaredFailure_reachesTheClientAsTheSameError() = runBlocking<Unit> {
        val jane = HttpActionRunner(Transport(token = "user-jane"))
        val empty = assertFailsWith<ApiException> { jane.run(PlaceOrder(ball.copy(items = emptyList()))) }
        assertEquals(OrderStructs.Error.EMPTY_ORDER, empty.error)
        shop.orders.outOfReach = true
        assertEquals(Api.Error.UNAVAILABLE, assertFailsWith<ApiException> { jane.run(PlaceOrder(ball)) }.error)
    }

    @Test
    fun aFailureTheActionDoesNotDeclare_reachesTheClientAsTheServersMistake() = runBlocking<Unit> {
        // PlaceOrder declares EMPTY_ORDER and SOLD_OUT, not NOT_FOUND: the server answers api.INTERNAL, not the code
        val mistaken = Shop(placeOrder = { Failing(ApiException(OrderStructs.Error.NOT_FOUND, "No such order 7")) })
        RestTestServer(secured(mistaken)).use { faulty ->
            val response = faulty.client().bearer("user-jane")
                .post("/api/orders", """{"customer":"jane","items":["ball"]}""")
            assertEquals(500, response.status)
            assertEquals("api.INTERNAL", response.json().asJsonObject["code"].asString)
            val runner = HttpActionRunner(Transport(token = "user-jane", at = faulty))
            val e = assertFailsWith<ApiException> { runner.run(PlaceOrder(ball)) }
            assertEquals(Api.Error.INTERNAL, e.error)
            assertEquals(Api.Error.INTERNAL.message, e.message, "the detail stays in the server's log")
        }
    }

    @Test
    fun aMalformedRequest_isInvalidInput_andRunsNothing() {
        val client = server.client().bearer("user-jane")
        for (body in listOf("""{"customer":"jane"}""", """{"customer":"jane","items":[1}""", "[]", "")) {
            val response = client.post("/api/orders", body)
            assertEquals(400, response.status, body)
            assertEquals("api.INVALID_INPUT", response.json().asJsonObject["code"].asString, body)
        }
        assertEquals(400, client.get("/api/orders/forty-two").status)
        assertEquals(0, shop.placeOrderCalls)
    }

    @Test
    fun aWrite_isCarriedOutOncePerCall() = runBlocking<Unit> {
        val transport = Transport(token = "user-jane", requestId = { "the-same-call" })
        val jane = HttpActionRunner(transport)
        assertEquals(1L, jane.run(PlaceOrder(ball)).orderId)
        assertEquals(1L, jane.run(PlaceOrder(ball)).orderId, "a copy gets the first answer")
        assertEquals(1, shop.placeOrderCalls)
        transport.requestId = { UUID.randomUUID().toString() }
        assertEquals(2L, jane.run(PlaceOrder(ball)).orderId)
    }

    @Test
    fun theAnswer_carriesTheServersTimeAndTheImplementationsHeaders() = runBlocking<Unit> {
        val response = server.client().bearer("user-jane")
            .post("/api/orders", """{"customer":"jane","items":["ball"]}""")
        assertTrue(response.header("Server-Timing")!!.contains("action;dur="), response.header("Server-Timing"))
        assertEquals("1", response.header("X-Order"))
    }

    /** With the API's own `Server-Timing` on, the action's time is one of its measurements, and the client reads it. */
    @Test
    fun withTheApisServerTimingOn_theActionsTimeIsAMeasurementBeforeTotal() = runBlocking<Unit> {
        val timed = RestTestServer(RestApi {
            serverTiming {}
            actions(shop.invoker, ORDER_CONTRACTS) { call -> call.principal?.id }
        })
        timed.use {
            val header = it.client().get("/api/catalog").header("Server-Timing")!!
            val measured = assertNotNull(
                Regex("""^action;dur=([0-9.]+), total;dur=[0-9.]+$""").matchEntire(header),
                header,
            )
            // the client reads the action's measurement (written to the microsecond, a quick one still reads as a time)
            val millis = measured.groupValues[1].toDouble()
            assertEquals(round(millis * 1000).toLong(), ApiTiming.serverOf(header).inWholeMicroseconds, header)
        }
    }

    @Test
    fun theRoutes_refuseToServeWhatTheInvokerDoesNotDo() {
        val e = assertFailsWith<IllegalStateException> {
            RestApi { actions(shop.invoker, ORDER_CONTRACTS.drop(1)) { call -> call.principal?.id } }
        }
        assertTrue(e.message!!.contains("Not declared"), e.message)
    }

    // :: Description

    private fun operation(path: String, method: String): JsonObject {
        val document = JsonParser.parseString(server.client().get("/openapi.json").body).asJsonObject
        return document["paths"].asJsonObject[path].asJsonObject[method].asJsonObject
    }

    @Test
    fun aPathNoActionHas_isNotFound_andOneUnderAnotherMethod_isNotAllowed_eachWithItsCode() {
        val missing = server.client().get("/api/no/such/thing")
        assertEquals(404, missing.status)
        assertEquals("api.NOT_FOUND", missing.json().asJsonObject["code"].asString, missing.body)
        // /orders answers POST (placing an order), not PUT
        val wrongMethod = server.client().put("/api/orders", "{}")
        assertEquals(405, wrongMethod.status)
        assertEquals("api.METHOD_NOT_ALLOWED", wrongMethod.json().asJsonObject["code"].asString, wrongMethod.body)
        assertEquals("POST", wrongMethod.header("Allow"), "the methods the path has")
        // an action's own route is still matched first
        assertEquals(200, server.client().get("/api/catalog").status)
    }

    @Test
    fun aRouteRegisteredAfterTheActions_underTheirPrefix_isStillReached_andTwoCallsOfActionsGoTogether() {
        val other = Shop()
        RestTestServer(RestApi {
            actions(shop.invoker, ORDER_CONTRACTS) { call -> call.principal?.id }
            get("/api/extra", public = true) { RestResponse.ok(mapOf("extra" to true)) }
            actions(other.invoker, ORDER_CONTRACTS, prefix = "/api/v2") { call -> call.principal?.id }
        }).use { two ->
            assertEquals(200, two.client().get("/api/extra").status)
            assertEquals(200, two.client().get("/api/v2/catalog").status)
            val missing = two.client().get("/api/v2/nothing")
            assertEquals("api.NOT_FOUND", missing.json().asJsonObject["code"].asString, missing.body)
            // a route the server has under another method, wherever it was registered
            val wrong = two.client().delete("/api/extra")
            assertEquals("api.METHOD_NOT_ALLOWED", wrong.json().asJsonObject["code"].asString, wrong.body)
            assertEquals("GET", wrong.header("Allow"), "the methods the path has")
        }
    }

    @Test
    fun aPathVariable_isListedOnce_asTheContractDescribesIt() {
        val parameters = operation("/api/orders/{orderId}", "get")["parameters"].asJsonArray.map { it.asJsonObject }
        val orderId = parameters.filter { it["name"].asString == "orderId" }
        assertEquals(1, orderId.size, "$parameters")
        assertEquals("integer", orderId.single()["schema"].asJsonObject["type"].asString)
        assertEquals("The order", orderId.single()["description"].asString)
    }

    @Test
    fun everyFailure_hasTheErrorBody_andASuccess_itsServerTiming() {
        val responses = operation("/api/orders", "post")["responses"].asJsonObject
        for ((status, response) in responses.entrySet()) {
            val answer = response.asJsonObject
            if (status.startsWith("2")) {
                assertTrue(answer["headers"].asJsonObject.has("Server-Timing"), status)
            } else {
                val schema = answer["content"].asJsonObject["application/json"].asJsonObject["schema"].asJsonObject
                assertEquals("#/components/schemas/ApiErrorBody", schema["\$ref"].asString, status)
            }
        }
    }

    /** Every action route is public to the pipeline; the description still says which ones need the session. */
    @Test
    fun onlyAPublicAction_isDescribedAsNeedingNoCredentials() {
        // each operation says its own: the bearer token on one that needs a session, nothing on a public one
        val placeSecurity = operation("/api/orders", "post")["security"].asJsonArray
        assertEquals("bearer", placeSecurity[0].asJsonObject.keySet().single())
        assertEquals(1, operation("/api/orders/{orderId}", "get")["security"].asJsonArray.size())
        assertEquals(null, operation("/api/catalog", "get")["security"], "public")
    }

    @Test
    fun eachAction_isDescribedFromItsContract() {
        val place = operation("/api/orders", "post")
        assertEquals("Places an order for the caller", place["summary"].asString)
        assertEquals("PlaceOrder", place["operationId"].asString)
        assertEquals(listOf("order"), place["tags"].asJsonArray.map { it.asString })
        assertNotNull(place["requestBody"])
        val responses = place["responses"].asJsonObject
        assertTrue(responses["409"].asJsonObject["description"].asString.contains("`order.SOLD_OUT`"))
        assertTrue(responses["401"].asJsonObject["description"].asString.contains("`api.SESSION_EXPIRED`"))

        val mine = operation("/api/orders/mine", "get")
        val params = mine["parameters"].asJsonArray.map { it.asJsonObject }
        assertEquals(listOf("item", "id"), params.map { it["name"].asString })
        assertEquals("array", params[1]["schema"].asJsonObject["type"].asString)

        val catalog = operation("/api/catalog", "get")
        assertTrue(
            !catalog["responses"].asJsonObject.has("401"),
            "a public action is not refused for want of a session",
        )
        assertTrue(operation("/api/orders/{orderId}", "delete")["responses"].asJsonObject.has("204"))
    }

    /** Exactly what each may answer: a refused request only with inputs, a 429 only when declared. */
    @Test
    fun eachAction_isDescribedWithExactlyTheFailuresItMayAnswer() {
        fun codes(path: String, method: String) = operation(path, method)["responses"].asJsonObject.entrySet()
            .filter { it.key.toInt() >= 400 }
            .flatMap { response ->
                val description = response.value.asJsonObject["description"].asString
                Regex("`([a-z]+\\.[A-Z_]+)`").findAll(description).map { it.groupValues[1] }
            }
            .toSet()
        assertEquals(
            setOf("api.UNAVAILABLE", "api.INTERNAL"),
            codes("/api/catalog", "get"),
            "public, and nothing to refuse in its request",
        )
        assertEquals(
            setOf("order.NOT_FOUND", "api.INVALID_INPUT", "api.SESSION_EXPIRED", "api.UNAVAILABLE", "api.INTERNAL"),
            codes("/api/orders/{orderId}", "get"),
        )
        val mine = operation("/api/orders/mine", "get")["responses"].asJsonObject
        assertTrue(mine.entrySet().none { it.key == "429" }, "no action here counts its calls")
        val placeResponses = operation("/api/orders", "post")["responses"].asJsonObject
        val place = placeResponses["409"].asJsonObject["description"].asString
        assertTrue(
            "`order.SOLD_OUT`" in place && "`api.IN_PROGRESS`" in place,
            "a write may meet a copy of itself on its way: $place",
        )
        assertTrue(!mine.has("409"), "a read has no copies to wait for")
    }

    /** An API that limits each caller per minute may refuse any of its actions: each says so. */
    @Test
    fun anApiThatLimitsItsCallers_describesTheLimitOnEveryAction() {
        // the security set up after the actions: the description is made once the whole API is
        RestTestServer(RestApi {
            openApi { title = "Shop" }
            actions(shop.invoker, ORDER_CONTRACTS) { call -> call.principal?.id }
            security {
                authenticator = BearerAuthenticator { token -> SimplePrincipal(token) }
                rateLimit { perMinute = { 100 } }
            }
        }).use { limited ->
            val document = JsonParser.parseString(limited.client().get("/openapi.json").body).asJsonObject
            val catalogGet = document["paths"].asJsonObject["/api/catalog"].asJsonObject["get"].asJsonObject
            val catalog = catalogGet["responses"].asJsonObject
            assertTrue(catalog["429"].asJsonObject["description"].asString.contains("`api.TOO_MANY_REQUESTS`"))
        }
    }
}
