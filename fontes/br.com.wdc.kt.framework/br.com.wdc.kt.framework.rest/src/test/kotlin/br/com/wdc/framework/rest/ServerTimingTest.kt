package br.com.wdc.framework.rest

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.sample.ORDER_CONTRACTS
import br.com.wdc.framework.api.server.ApiDispatcher
import br.com.wdc.framework.rest.action.Shop
import br.com.wdc.framework.rest.testing.RestTestServer
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `Server-Timing` on the API's answers: the action's time and the total, the total alone for a refusal. */
class ServerTimingTest {

    private val total = Regex("""^total;dur=\d+\.\d{3}$""")

    private val server = RestTestServer { config ->
        Cors.install(config) { anyOrigin(); exposedHeaders += Api.SERVER_TIMING_HEADER; exposedHeaders += "X-Other" }
        JavalinApiRoutes.configure(config, ApiDispatcher(Shop().invoker, ORDER_CONTRACTS))
        JavalinApiRoutes.beside(config, "/beside")
        config.routes.get("/beside") { ctx -> ctx.result("ok") }
    }

    @AfterTest
    fun stop() = server.close()

    @Test
    fun anAction_saysItsTime_beforeTheTotal() {
        val header = server.client().get("/api/catalog").header("Server-Timing")!!
        assertTrue(Regex("""^action;dur=\d+\.\d{3}, total;dur=\d+\.\d{3}$""").matches(header), header)
    }

    @Test
    fun aRefusal_andARouteBeside_sayTheTotalOnly() {
        for (response in listOf(
            server.client().get("/api/nowhere"),
            server.client().get("/api/orders/mine"),
            server.client().get("/beside"),
        )) {
            val header = response.header("Server-Timing")
            assertTrue(header != null && total.matches(header), "$response: $header")
        }
    }

    @Test
    fun aPreflight_saysNoTime() {
        val preflight = server.client().send(
            "OPTIONS", "/api/catalog",
            extraHeaders = mapOf("Origin" to "https://app.example", "Access-Control-Request-Method" to "GET"),
        )
        assertEquals(204, preflight.status)
        assertNull(preflight.header("Server-Timing"))
    }

    @Test
    fun cors_exposesTheHeader() {
        val preflight = server.client().send(
            "OPTIONS", "/api/catalog",
            extraHeaders = mapOf("Origin" to "https://app.example", "Access-Control-Request-Method" to "GET"),
        )
        val response = server.client().header("Origin", "https://app.example").get("/api/catalog")
        val exposed = preflight.header("Access-Control-Expose-Headers")!!
        assertTrue("Server-Timing" in exposed && "X-Other" in exposed, exposed)
        assertTrue("Server-Timing" in response.header("Access-Control-Expose-Headers")!!)
    }
}
