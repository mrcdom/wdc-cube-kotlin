package br.com.wdc.store.backend.controller

import io.javalin.Javalin
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The web cache fetches only from the hosts it is given: another host, and a path with a dot segment, are `404` and
 * fetch nothing; a redirect is followed to a listed host alone, and the answer is kept on disk.
 */
class WebCacheControllerTest {

    /** What the network answers, by address; anything else is `404`. */
    private val answers = HashMap<String, WebCacheController.Fetched>()
    private val fetched: MutableList<URI> = CopyOnWriteArrayList()

    private lateinit var cacheDir: Path
    private lateinit var app: Javalin
    private var port = 0

    @BeforeTest
    fun start() {
        cacheDir = Files.createTempDirectory("web-cache-test")
        val controller = WebCacheController(cacheDir, listOf("cdn.example.com", "fonts.example.com")) { uri ->
            fetched.add(uri)
            answers[uri.toString()] ?: WebCacheController.Fetched(404, null, empty())
        }
        app = Javalin.create { config -> WebCacheController.configure(config, controller) }
        app.start("127.0.0.1", 0)
        port = app.port()
    }

    @AfterTest
    fun stop() {
        app.stop()
        cacheDir.toFile().deleteRecursively()
    }

    @Test
    fun aListedHost_isFetchedOnce_andKept() {
        answers["https://cdn.example.com/lib/a.js"] = ok("let a = 1;")

        val first = get("/web-cache/cdn.example.com/lib/a.js")
        val second = get("/web-cache/cdn.example.com/lib/a.js")

        assertEquals(200, first.statusCode())
        assertEquals("let a = 1;", first.body())
        assertEquals("let a = 1;", second.body())
        assertEquals(1, fetched.size)
        assertTrue(Files.exists(cacheDir.resolve("cdn.example.com/lib/a.js")))
    }

    @Test
    fun aHostOffTheList_isNotFound_andNothingIsFetched() {
        val response = get("/web-cache/169.254.169.254/latest/meta-data/iam.js")

        assertEquals(404, response.statusCode())
        assertTrue(fetched.isEmpty())
    }

    @Test
    fun aPathWithADotSegment_isNotFound_andNothingIsFetched() {
        assertEquals(404, get("/web-cache/cdn.example.com/lib/%2e%2e/x.js").statusCode())
        assertEquals(404, get("/web-cache/cdn.example.com/./x.js").statusCode())
        assertTrue(fetched.isEmpty())
        assertTrue(WebCacheController.hasDotSegment("a/../b"))
        assertFalse(WebCacheController.hasDotSegment("a/..b/c.js"))
    }

    @Test
    fun aRedirectToAListedHost_isFollowed() {
        answers["https://fonts.example.com/css"] = redirect("https://cdn.example.com/f.css")
        answers["https://cdn.example.com/f.css"] = ok("body {}")

        val response = get("/web-cache/fonts.example.com/css")

        assertEquals(200, response.statusCode())
        assertEquals("body {}", response.body())
    }

    @Test
    fun aRedirectOffTheList_isNotFollowed() {
        answers["https://cdn.example.com/lib/b.js"] = redirect("https://internal.example.net/secret.js")

        val response = get("/web-cache/cdn.example.com/lib/b.js")

        assertEquals(502, response.statusCode())
        assertEquals(listOf(URI.create("https://cdn.example.com/lib/b.js")), fetched.toList())
        assertFalse(Files.exists(cacheDir.resolve("cdn.example.com/lib/b.js")))
    }

    @Test
    fun redirectsInALoop_stopAfterTheirLimit() {
        answers["https://cdn.example.com/loop.js"] = redirect("/loop.js")

        val response = get("/web-cache/cdn.example.com/loop.js")

        assertEquals(502, response.statusCode())
        assertEquals(WebCacheController.MAX_REDIRECTS + 1, fetched.size)
    }

    private fun get(path: String): HttpResponse<String> = HttpClient.newHttpClient().use { client ->
        client.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path")).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
    }

    private companion object {
        fun ok(body: String) = WebCacheController.Fetched(200, null, ByteArrayInputStream(body.toByteArray()))

        fun redirect(location: String) = WebCacheController.Fetched(302, location, empty())

        fun empty(): InputStream = ByteArrayInputStream(ByteArray(0))
    }
}
