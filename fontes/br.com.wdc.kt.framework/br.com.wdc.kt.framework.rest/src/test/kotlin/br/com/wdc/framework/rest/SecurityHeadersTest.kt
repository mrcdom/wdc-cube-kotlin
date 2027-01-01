package br.com.wdc.framework.rest

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.server.ApiDispatcher
import br.com.wdc.framework.api.server.Shop
import br.com.wdc.framework.rest.testing.RestTestServer
import br.com.wdc.framework.rest.testing.TestResponse
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The security headers on every answer under the API's base, on the routes served beside it, and nowhere else. */
class SecurityHeadersTest {

    private val noCache = mapOf("Cache-Control" to "no-store")

    private val security = mapOf(
        "X-Content-Type-Options" to "nosniff",
        "X-Frame-Options" to "DENY",
        "Referrer-Policy" to "no-referrer",
    )

    private val server = RestTestServer { config ->
        Cors(CorsSettings(allowAll = true, allowedHosts = listOf(), allowCredentials = false)).configure(config)
        config.http.maxRequestSize = 1000
        Shop().registry.let { JavalinApiRoutes.configure(config, "", it, ApiDispatcher(it)) }
        JavalinApiRoutes.beside(config, "/image/{id}")
        config.routes.get("/image/{id}") { ctx ->
            if (ctx.pathParam("id") == "none") throw ApiException(Api.Error.NOT_FOUND)
            ctx.header("Cache-Control", "no-cache")
            ctx.result("image")
        }
        config.routes.exception(ApiException::class.java) { failure, ctx -> JavalinApiRoutes.answerFailure(ctx, failure) }
        config.routes.get("/page") { ctx -> ctx.result("page") }
        JavalinApiRoutes.document(config, "/openapi.json", "{}")
    }

    @AfterTest
    fun stop() = server.close()

    private fun assertAll(response: TestResponse, expected: Map<String, String>) {
        expected.forEach { (name, value) -> assertEquals(value, response.header(name), "$name in $response") }
    }

    @Test
    fun everyOutcomeUnderTheBase_carriesThem() {
        val client = server.client()
        val all = noCache + security

        val ok = client.get("/api/catalog")
        assertEquals(200, ok.status)
        assertAll(ok, all)

        val unauthenticated = client.get("/api/orders/mine")
        assertEquals(401, unauthenticated.status)
        assertAll(unauthenticated, all)

        val notFound = client.get("/api/nowhere")
        assertEquals(404, notFound.status)
        assertAll(notFound, all)

        val notAllowed = client.put("/api/orders", "{}")
        assertEquals(405, notAllowed.status)
        assertAll(notAllowed, all)

        val tooLarge = client.bearer("user-jane").post("/api/orders", "x".repeat(2000))
        assertEquals(413, tooLarge.status)
        assertEquals("api.INVALID_INPUT", tooLarge.json().asJsonObject["code"].asString, tooLarge.body)
        assertAll(tooLarge, all)
    }

    @Test
    fun aPreflight_isCorsToAnswer_beforeTheApi() {
        val preflight = server.client().send(
            "OPTIONS", "/api/catalog",
            extraHeaders = mapOf("Origin" to "https://app.example", "Access-Control-Request-Method" to "GET"),
        )
        assertEquals(204, preflight.status)
        assertEquals("*", preflight.header("Access-Control-Allow-Origin"))
        // answered before any other handler: the API's headers are not its
        assertNull(preflight.header("X-Frame-Options"))
    }

    @Test
    fun aRouteBesideTheApi_carriesThem_keepingItsOwnCacheControl_alsoWhenItFails() {
        val image = server.client().get("/image/1")
        assertEquals(200, image.status)
        assertAll(image, security + mapOf("Cache-Control" to "no-cache"))

        val missing = server.client().get("/image/none")
        assertEquals(404, missing.status)
        assertEquals("api.NOT_FOUND", missing.json().asJsonObject["code"].asString, missing.body)
        assertAll(missing, noCache + security)
    }

    @Test
    fun theDocument_carriesThemToo() {
        assertAll(server.client().get("/openapi.json"), noCache + security)
    }

    @Test
    fun aRouteOfTheServerOutsideTheApi_isLeftAsItIs() {
        val page = server.client().get("/page")
        assertEquals(200, page.status)
        (noCache.keys + security.keys).forEach { assertNull(page.header(it), "$it in $page") }
    }
}
