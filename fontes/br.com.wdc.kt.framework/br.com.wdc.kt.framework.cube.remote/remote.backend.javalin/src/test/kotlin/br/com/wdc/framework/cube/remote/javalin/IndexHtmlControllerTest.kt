package br.com.wdc.framework.cube.remote.javalin

import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import io.javalin.Javalin
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The page of a remote client starts its session: the host plants the id it signed, and keeps the page out of caches. */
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

    /** The `app_id` cookie of [response], as the host wrote it. */
    private fun sessionCookieOf(response: HttpResponse<String>): String? =
        response.headers().allValues("Set-Cookie").firstOrNull { it.startsWith("app_id=") }

    @Test
    fun thePageOfARemoteClient_comesWithANewSessionIdOfTheHost_andStaysOutOfCaches() {
        val ids = ArrayList<String>()
        for (page in listOf("/index.html", "/client/index.html")) {
            val response = get(page)
            assertEquals("the page", response.body())

            val cookie = sessionCookieOf(response) ?: error("no app_id cookie on $page: ${response.headers().map()}")
            val id = cookie.substringAfter("app_id=").substringBefore(';').trim('"')
            assertTrue(RemoteAppSecurity.isSessionId(id), cookie)
            ids += id
            // for the socket at the root, and only long enough for the page to read it
            assertTrue("path=/" in cookie.lowercase(), cookie)
            assertTrue("max-age=10" in cookie.lowercase(), cookie)

            assertEquals("no-cache, no-store", response.headers().firstValue("Cache-Control").orElse(null))
        }
        assertNotEquals(ids[0], ids[1], "each page starts a session of its own")
    }

    @Test
    fun aPageThatIsNoRemoteClients_startsNoSession() {
        val response = get("/other/index.html")
        assertEquals("another page", response.body())
        assertEquals(null, sessionCookieOf(response))
    }
}
