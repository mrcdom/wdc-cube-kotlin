package br.com.wdc.framework.rest

import br.com.wdc.framework.api.sample.ORDER_CONTRACTS
import br.com.wdc.framework.api.server.ApiDispatcher
import br.com.wdc.framework.rest.action.Shop
import br.com.wdc.framework.rest.testing.RestTestServer
import kotlin.test.Test
import kotlin.test.assertEquals

/** A body over the server's limit is refused, 413, with the API's failure body, under the base and beside it. */
class RequestSizeTest {

    private fun server(configure: (io.javalin.config.JavalinConfig) -> Unit = {}) = RestTestServer { config ->
        config.http.maxRequestSize = 1000
        JavalinApiRoutes.configure(config, ApiDispatcher(Shop().invoker, ORDER_CONTRACTS))
        JavalinApiRoutes.beside(config, "/upload")
        config.routes.post("/upload") { ctx -> ctx.result(ctx.body().length.toString()) }
        configure(config)
    }

    @Test
    fun aBodyOverTheLimit_isRefused_underTheBaseAndBesideIt() {
        server().use { server ->
            assertEquals("500", server.client().post("/upload", "y".repeat(500)).body)
            for (path in listOf("/upload", "/api/orders", "/api/nowhere")) {
                val refused = server.client().bearer("user-jane").post(path, "y".repeat(5000))
                assertEquals(413, refused.status, path)
                assertEquals("api.INVALID_INPUT", refused.json().asJsonObject["code"].asString, refused.body)
            }
        }
    }

    @Test
    fun aBodyOverTheLimit_staysA413_besideAServerThatAnswersEveryOtherFailureWith500() {
        // a backend that answers what nothing else took with a 500 of its own, as an application's server does
        server { config ->
            config.routes.exception(Exception::class.java) { _, ctx -> ctx.status(500).result("server failed") }
        }.use { server ->
            assertEquals(413, server.client().post("/upload", "y".repeat(5000)).status)
            assertEquals(413, server.client().post("/api/orders", "y".repeat(5000)).status)
        }
    }
}
