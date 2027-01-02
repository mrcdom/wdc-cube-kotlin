package br.com.wdc.framework.rest

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import io.javalin.Javalin
import io.javalin.http.HttpResponseException
import jakarta.servlet.DispatcherType
import jakarta.servlet.Filter
import jakarta.servlet.ServletInputStream
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletRequestWrapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.EnumSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.eclipse.jetty.ee10.servlet.FilterHolder

/**
 * An exception no one handled answers 500 with the API's failure body, code `api.INTERNAL`; a body over the server's
 * limit, 413 with the same body; and a route beside the API answers with its headers and its time.
 */
class FailureBodyRestTest {

    private fun get(javalin: Javalin, path: String): HttpResponse<String> = HttpClient.newHttpClient().use { http ->
        http.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:${javalin.port()}$path")).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
    }

    @Test
    fun anExceptionNoOneHandled_answersInternal_withTheFailureBody() {
        val javalin = Javalin.create { config ->
            config.routes.exception(Exception::class.java) { _, ctx ->
                JavalinApiRoutes.answerFailure(ctx, ApiException(Api.Error.INTERNAL))
            }
            config.routes.get("/broken") { throw IllegalStateException("a bug") }
        }.start("127.0.0.1", 0)
        try {
            val response = get(javalin, "/broken")

            assertEquals(500, response.statusCode())
            assertEquals("application/json", response.headers().firstValue("Content-Type").orElse(""))
            assertTrue(response.body().contains("\"code\":\"api.INTERNAL\""), response.body())
            assertTrue(!response.body().contains("a bug"), "the bug's text stays in the server")
        } finally {
            javalin.stop()
        }
    }

    @Test
    fun aBodyOverTheLimit_answers413_withTheFailureBody_andTheHeadersOfTheApi() {
        val javalin = Javalin.create { config ->
            config.http.maxRequestSize = 1024
            JavalinApiRoutes.beside(config, "/upload")
            config.routes.post("/upload") { ctx -> ctx.result("taken") }
        }.start("127.0.0.1", 0)
        try {
            val response = HttpClient.newHttpClient().use { http ->
                http.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:${javalin.port()}/upload"))
                        .POST(HttpRequest.BodyPublishers.ofByteArray(ByteArray(2048)))
                        .build(),
                    HttpResponse.BodyHandlers.ofString(),
                )
            }

            assertEquals(413, response.statusCode())
            assertTrue(response.body().contains("\"code\":\"api.INVALID_INPUT\""), response.body())
            assertTrue(response.body().contains("larger than the server takes"), response.body())
            assertEquals("nosniff", response.headers().firstValue("X-Content-Type-Options").orElse(null))
            assertTrue(response.headers().firstValue("Server-Timing").orElse("").startsWith("total;dur="))
        } finally {
            javalin.stop()
        }
    }

    /** What the web server refuses while the body is read, by the status it refuses it with. */
    @Test
    fun aBodyRefusedWithAnotherStatus_answersTheErrorOfThatStatus_notThatItIsTooLarge() {
        assertRefusedBody(400, "No such encoding", "api.INVALID_INPUT", "No such encoding")
        assertRefusedBody(429, "a detail", "api.TOO_MANY_REQUESTS", Api.Error.TOO_MANY_REQUESTS.message)
        assertRefusedBody(504, "a detail", "api.UNAVAILABLE", Api.Error.UNAVAILABLE.message)
        assertRefusedBody(408, "a detail", "api.INTERNAL", Api.Error.INTERNAL.message)
    }

    private fun assertRefusedBody(status: Int, detail: String, code: String, message: String) {
        val refusing = Filter { request, response, chain ->
            chain.doFilter(
                object : HttpServletRequestWrapper(request as HttpServletRequest) {
                    override fun getInputStream(): ServletInputStream = throw HttpResponseException(status, detail)
                },
                response,
            )
        }
        val javalin = Javalin.create { config ->
            config.jetty.modifyServletContextHandler { handler ->
                handler.addFilter(FilterHolder(refusing), "/*", EnumSet.of(DispatcherType.REQUEST))
            }
            JavalinApiRoutes.beside(config, "/upload")
            config.routes.post("/upload") { ctx -> ctx.result("taken") }
        }.start("127.0.0.1", 0)
        try {
            val response = HttpClient.newHttpClient().use { http ->
                http.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:${javalin.port()}/upload"))
                        .POST(HttpRequest.BodyPublishers.ofString("{}"))
                        .build(),
                    HttpResponse.BodyHandlers.ofString(),
                )
            }

            assertEquals(status, response.statusCode())
            assertEquals("""{"code":"$code","message":"$message"}""", response.body())
            assertEquals("nosniff", response.headers().firstValue("X-Content-Type-Options").orElse(null))
        } finally {
            javalin.stop()
        }
    }

    @Test
    fun aRouteBesideTheApi_carriesItsHeadersAndItsTime_keepingItsOwnCache() {
        val javalin = Javalin.create { config ->
            JavalinApiRoutes.beside(config, "/picture/{id}.png")
            config.routes.get("/picture/{id}.png") { ctx -> ctx.header("Cache-Control", "no-cache").result("png") }
        }.start("127.0.0.1", 0)
        try {
            val response = get(javalin, "/picture/7.png")

            assertEquals(200, response.statusCode())
            val headers = response.headers()
            assertEquals("nosniff", headers.firstValue("X-Content-Type-Options").orElse(null))
            assertEquals("DENY", headers.firstValue("X-Frame-Options").orElse(null))
            assertEquals("no-cache", headers.firstValue("Cache-Control").orElse(null))
            assertEquals(1, headers.allValues("Server-Timing").size)
            assertTrue(headers.firstValue("Server-Timing").orElse("").matches(Regex("total;dur=[0-9.]+")))
        } finally {
            javalin.stop()
        }
    }

    @Test
    fun theOpenApiDocument_carriesTheHeadersOfTheApi() {
        val javalin = Javalin.create { config -> JavalinApiRoutes.document(config, "/openapi.json", "{}") }
            .start("127.0.0.1", 0)
        try {
            val response = get(javalin, "/openapi.json")

            assertEquals(200, response.statusCode())
            assertEquals("{}", response.body())
            val headers = response.headers()
            assertEquals("nosniff", headers.firstValue("X-Content-Type-Options").orElse(null))
            assertEquals("DENY", headers.firstValue("X-Frame-Options").orElse(null))
            assertEquals("no-referrer", headers.firstValue("Referrer-Policy").orElse(null))
            assertEquals("no-store", headers.firstValue("Cache-Control").orElse(null))
        } finally {
            javalin.stop()
        }
    }
}
