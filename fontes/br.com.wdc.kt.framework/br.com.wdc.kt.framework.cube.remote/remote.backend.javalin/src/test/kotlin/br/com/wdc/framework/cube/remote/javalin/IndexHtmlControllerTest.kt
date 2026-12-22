package br.com.wdc.framework.cube.remote.javalin

import io.javalin.Javalin
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The page of a remote client stays out of caches, and carries no session id: each tab asks for its own. */
class IndexHtmlControllerTest {

    private val server: Javalin = Javalin.create { config ->
        IndexHtmlController.configure(config, "client")
        config.routes.get("/index.html") { ctx -> ctx.result("the page") }
        config.routes.get("/client/index.html") { ctx -> ctx.result("the page") }
        config.routes.get("/other/index.html") { ctx -> ctx.result("another page") }
    }.start("127.0.0.1", 0)

    private val http = HttpClient.newHttpClient()

    @AfterTest
    fun stop() {
        server.stop()
    }

    private fun get(path: String): HttpResponse<String> = http.send(
        HttpRequest.newBuilder(URI("http://127.0.0.1:${server.port()}$path")).build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    @Test
    fun thePageOfARemoteClient_staysOutOfCaches_andPlantsNoCookie() {
        for (page in listOf("/index.html", "/client/index.html")) {
            val response = get(page)
            assertEquals("the page", response.body())
            assertEquals("no-cache, no-store", response.headers().firstValue("Cache-Control").orElse(null), page)
            assertTrue(response.headers().allValues("Set-Cookie").isEmpty(), "$page: ${response.headers().map()}")
        }
    }

    @Test
    fun aPageThatIsNoRemoteClients_isLeftAsItIs() {
        val response = get("/other/index.html")
        assertEquals("another page", response.body())
        assertEquals(null, response.headers().firstValue("Cache-Control").orElse(null))
    }
}
