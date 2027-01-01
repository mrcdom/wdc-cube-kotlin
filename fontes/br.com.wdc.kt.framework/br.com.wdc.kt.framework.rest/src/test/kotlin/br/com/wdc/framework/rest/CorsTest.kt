package br.com.wdc.framework.rest

import io.javalin.Javalin
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * CORS: an origin allowed gets the headers that let its page read the response; one not allowed gets none — the
 * browser then keeps the response from the page — but is not refused, so a request that is not a browser's reading
 * across origins still works. A request from the server's own origin is no cross-origin request.
 */
class CorsTest {

    private val hosts = listOf(
        "tauri://localhost", "https://store.example.com", "http://localhost:8080", "*.example.org", "shop.example.net",
    )

    private var app: Javalin? = null

    @AfterTest
    fun tearDown() {
        app?.stop()
    }

    // :: which origins

    @Test
    fun allowsTheListedOrigins() {
        assertTrue(Cors.allows("https://store.example.com", hosts))
        assertTrue(Cors.allows("HTTPS://Store.Example.com", hosts))
        assertTrue(Cors.allows("http://localhost:8080", hosts))
        assertTrue(Cors.allows("tauri://localhost", hosts))
        assertTrue(Cors.allows("https://shop.example.net", hosts), "a host without a scheme means https")
        assertTrue(Cors.allows("https://a.b.example.org", hosts), "*. allows the subdomains")
    }

    @Test
    fun refusesTheOthers() {
        assertFalse(Cors.allows("http://store.example.com", hosts))
        assertFalse(Cors.allows("https://store.example.com:8443", hosts))
        assertFalse(Cors.allows("http://localhost:3000", hosts))
        assertFalse(Cors.allows("http://shop.example.net", hosts))
        assertFalse(Cors.allows("https://example.org", hosts), "the domain itself is not its subdomain")
        assertFalse(Cors.allows("https://evilexample.org", hosts))
        assertFalse(Cors.allows("null", hosts))
        assertFalse(Cors.allows(null, hosts))
    }

    @Test
    fun anOrigin_isComparedByItsParts_theDefaultPortFilledIn() {
        assertTrue(Cors.allows("https://store.example.com:443", hosts))
        assertTrue(Cors.allows("https://store.example.com", listOf("https://store.example.com:443")))
        assertTrue(Cors.allows("http://shop.example.net", listOf("http://shop.example.net:80")))
        assertTrue(Cors.allows("https://a.example.org:443", hosts), "*. on the default port, written or not")
        assertFalse(Cors.allows("https://store.example.com:80", listOf("https://store.example.com")))
    }

    @Test
    fun theServersOwnOrigin_isNamedByItsHost() {
        assertTrue(Cors.isSameOrigin("http://localhost:18080", "localhost:18080"))
        assertTrue(Cors.isSameOrigin("https://store.example.com", "store.example.com"))
        assertTrue(Cors.isSameOrigin("https://store.example.com", "Store.Example.com:443"))
        assertTrue(Cors.isSameOrigin("http://store.example.com:80", "store.example.com"))
        assertTrue(Cors.isSameOrigin("http://[::1]:8080", "[::1]:8080"))

        assertFalse(Cors.isSameOrigin("http://localhost:3000", "localhost:18080"))
        assertFalse(Cors.isSameOrigin("http://evil.example.com:18080", "localhost:18080"))
        assertFalse(Cors.isSameOrigin("https://store.example.com", "store.example.com:80"))
        assertFalse(Cors.isSameOrigin("null", "localhost:18080"))
        assertFalse(Cors.isSameOrigin("tauri://localhost", "localhost"))
        assertFalse(Cors.isSameOrigin(null, "localhost:18080"))
        assertFalse(Cors.isSameOrigin("http://localhost:18080", null))
    }

    // :: over HTTP

    /** Its own pages call it from wherever it is reached: not listed, and no CORS headers, which they do not need. */
    @Test
    fun aRequestFromTheServersOwnOrigin_isNoCorsRequest() {
        val port = start(CorsSettings(false, hosts, true))

        val response = get(port, "http://127.0.0.1:$port")

        assertEquals(200, response.statusCode())
        assertEquals("pong", response.body())
        assertEquals(null, header(response, "Access-Control-Allow-Origin"))
        assertEquals("Origin", header(response, "Vary"))
    }

    @Test
    fun anAllowedOrigin_getsTheHeaders() {
        val port = start(CorsSettings(false, hosts, true))

        val response = get(port, "https://store.example.com")

        assertEquals(200, response.statusCode())
        assertEquals("https://store.example.com", header(response, "Access-Control-Allow-Origin"))
        assertEquals("true", header(response, "Access-Control-Allow-Credentials"))
    }

    /** Not a 400: the request is served, without the headers that would let a page of that origin read it. */
    @Test
    fun anOriginNotAllowed_isServedWithoutTheHeaders() {
        val port = start(CorsSettings(false, hosts, true))

        val response = get(port, "https://evil.example.com")

        assertEquals(200, response.statusCode())
        assertEquals("pong", response.body())
        assertEquals(null, header(response, "Access-Control-Allow-Origin"))
    }

    @Test
    fun thePreflightOfAnAllowedOrigin_isAnswered() {
        val port = start(CorsSettings(false, hosts, true))

        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/ping"))
            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
            .header("Origin", "https://store.example.com")
            .header("Access-Control-Request-Method", "PUT")
            .header("Access-Control-Request-Headers", "authorization, x-tx-id")
            .build()
        val response = HttpClient.newHttpClient().use { it.send(request, HttpResponse.BodyHandlers.ofString()) }

        assertTrue(response.statusCode() / 100 == 2, response.statusCode().toString())
        assertEquals("https://store.example.com", header(response, "Access-Control-Allow-Origin"))
        assertTrue(header(response, "Access-Control-Allow-Methods").orEmpty().contains("PUT"))
        assertEquals("authorization, x-tx-id", header(response, "Access-Control-Allow-Headers"))
    }

    @Test
    fun allowAll_letsAnyOriginRead_withoutCredentials() {
        val port = start(CorsSettings(true, listOf(), false))

        val response = get(port, "https://anywhere.example.com")

        assertEquals("*", header(response, "Access-Control-Allow-Origin"))
        assertEquals(null, header(response, "Access-Control-Allow-Credentials"))
        assertEquals("Server-Timing", header(response, "Access-Control-Expose-Headers"))
    }

    @Test
    fun allowAll_withCredentials_isRefused() {
        assertFailsWith<IllegalArgumentException> { CorsSettings(true, listOf(), true) }
    }

    /** A wildcard is for https, at its default port: any other stops the start, saying why. */
    @Test
    fun anInvalidWildcard_isRefusedAtTheStart_withTheReason() {
        for (invalid in listOf(
            "http://*.example.org", "https://*.example.org:443", "*.example.org:8443", "*.", "*.example.org/shop",
            "shop.*.example.org", "*",
        )) {
            val refused = assertFailsWith<IllegalArgumentException>(invalid) { CorsSettings(false, listOf(invalid), true) }
            assertTrue(
                refused.message.orEmpty().contains("a wildcard is only for https, with no port written"),
                refused.message,
            )
        }
        // the two ways to write one, both read the same
        val written = listOf("https://*.example.org")
        CorsSettings(false, written, true)
        assertTrue(Cors.allows("https://a.example.org", written))
        assertFalse(Cors.allows("http://a.example.org", written))
        assertFalse(Cors.allows("https://a.example.org:8443", written))
    }

    /** An entry that is no origin stops the start, rather than being left out in silence. */
    @Test
    fun anEntryThatIsNoOrigin_isRefusedAtTheStart() {
        for (invalid in listOf(
            "https://shop.example.org/", "https://shop.example.org/app", "https://user@shop.example.org",
            "shop example.org", "https://shop.example.org?x=1", "", "://",
        )) {
            val refused = assertFailsWith<IllegalArgumentException>(invalid) { CorsSettings(false, listOf(invalid), true) }
            assertTrue(refused.message.orEmpty().contains("Not a valid origin"), refused.message)
        }
        // the forms the class reads
        CorsSettings(
            false, listOf("https://shop.example.org", "shop.example.org:8443", "http://localhost:8080", "tauri://localhost"),
            true,
        )
    }

    // -------------------------------------------------------------------------

    @Test
    fun everyAnswer_variesByOrigin_whenThePolicyIsNotStar_withOrWithoutOne_andAddsToAVaryAlreadyThere() {
        val cors = Cors(CorsSettings(false, hosts, true))
        val app = Javalin.create { config ->
            cors.configure(config)
            config.routes.get("/ping") { ctx -> ctx.result("pong") }
            config.routes.get("/encoded") { ctx ->
                Cors.addVary(ctx, "Accept-Encoding")
                ctx.result("pong")
            }
        }
        this.app = app
        app.start("127.0.0.1", 0)
        val port = app.port()

        assertEquals("Origin", header(get(port, "https://store.example.com"), "Vary"))
        assertEquals("Origin", header(get(port, "https://evil.example.com"), "Vary"), "a refused origin too")
        val none = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/ping")).build()
        val encoded = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/encoded")).build()
        HttpClient.newHttpClient().use { http ->
            assertEquals("Origin", header(http.send(none, HttpResponse.BodyHandlers.ofString()), "Vary"), "no Origin at all")
            assertEquals("Origin, Accept-Encoding", header(http.send(encoded, HttpResponse.BodyHandlers.ofString()), "Vary"))
        }
    }

    @Test
    fun allowAll_doesNotVary() {
        val port = start(CorsSettings(true, listOf(), false))
        assertEquals(null, header(get(port, "https://anywhere.example.com"), "Vary"))
    }

    private fun start(settings: CorsSettings): Int {
        val cors = Cors(settings)
        val app = Javalin.create { config ->
            cors.configure(config)
            config.routes.get("/ping") { ctx -> ctx.result("pong") }
        }
        this.app = app
        app.start("127.0.0.1", 0)
        return app.port()
    }

    private fun get(port: Int, origin: String): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/ping")).header("Origin", origin).build()
        return HttpClient.newHttpClient().use { it.send(request, HttpResponse.BodyHandlers.ofString()) }
    }

    private fun header(response: HttpResponse<*>, name: String): String? = response.headers().firstValue(name).orElse(null)
}
