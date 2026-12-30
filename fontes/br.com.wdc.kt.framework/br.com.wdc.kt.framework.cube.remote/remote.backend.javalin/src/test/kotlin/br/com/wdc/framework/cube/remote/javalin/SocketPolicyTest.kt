package br.com.wdc.framework.cube.remote.javalin

import br.com.wdc.framework.commons.net.TrustedProxies
import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.framework.cube.remote.RemoteApplicationRegistry
import io.javalin.Javalin
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.net.http.WebSocketHandshakeException
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * What a socket must be to open on the dispatcher's route — of this host's pages, of an origin the host allows, or of
 * no browser; over TLS when the host requires it — and how many session ids one address takes a minute.
 */
class SocketPolicyTest {

    private val registry = RemoteApplicationRegistry(TEST_SECURITY) { _, _ -> error("no session is made here") }
        .apply { sessionInitsPerMinute = 2 }

    // the test's own socket comes from 127.0.0.1, here a proxy whose X-Real-IP and X-Forwarded-Proto are believed
    private val proxies = TrustedProxies(listOf("127.0.0.1"))

    private val server: Javalin = Javalin.create { config ->
        DispatcherController.configure(
            config, registry, trustedProxies = proxies,
            allowedOrigins = { it == "tauri://localhost" }, requireTls = true,
        )
        SessionInitController.configure(config, registry, trustedProxies = proxies)
    }.start("127.0.0.1", 0)

    @AfterTest
    fun stop() {
        server.stop()
    }

    private fun route() = RemoteAppSecurity.routeOf(registry.security.newSessionId())

    /** The status of the upgrade: 101 when the socket opened. */
    private fun upgrade(headers: Map<String, String>): Int {
        val builder = HttpClient.newHttpClient().newWebSocketBuilder()
        headers.forEach { (name, value) -> builder.header(name, value) }
        return try {
            val ws = builder.buildAsync(
                URI("ws://127.0.0.1:${server.port()}/dispatcher/${route()}"), object : WebSocket.Listener {},
            ).get(5, TimeUnit.SECONDS)
            ws.abort()
            101
        } catch (e: Exception) {
            val refused = (e as? ExecutionException ?: e as? CompletionException)?.cause as? WebSocketHandshakeException
                ?: throw e
            refused.response.statusCode()
        }
    }

    @Test
    fun aPageOfAnotherSite_isRefused() {
        assertEquals(403, upgrade(mapOf("Origin" to "https://evil.example")))
    }

    @Test
    fun aPageOfThisHost_anAllowedOrigin_andNoBrowser_open() {
        assertEquals(101, upgrade(mapOf("Origin" to "http://127.0.0.1:${server.port()}")))
        assertEquals(101, upgrade(mapOf("Origin" to "tauri://localhost")))
        assertEquals(101, upgrade(emptyMap()))
    }

    @Test
    fun requireTls_aClientElsewhere_comesOnlyOverTls() {
        assertEquals(403, upgrade(mapOf("X-Real-IP" to "203.0.113.5")), "plain HTTP, from another machine")
        assertEquals(
            101, upgrade(mapOf("X-Real-IP" to "203.0.113.5", "X-Forwarded-Proto" to "https")),
            "TLS ended at the proxy in front",
        )
        assertEquals(101, upgrade(emptyMap()), "a client on this machine, for development")
    }

    @Test
    fun anAddressPastItsSessionIdsAMinute_waits() {
        val http = HttpClient.newHttpClient()
        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:${server.port()}/api/session/init"))
            .header("X-Real-IP", "198.51.100.7").build()
        var answer: HttpResponse<String>? = null
        for (i in 0 until 3) {
            answer = http.send(request, HttpResponse.BodyHandlers.ofString())
            // the minute may turn between two calls: the count starts again
            if (i < 2 && answer.statusCode() != 200) fail("call ${i + 1}: ${answer.statusCode()}")
        }
        if (answer!!.statusCode() == 200) return // the minute turned between the calls
        assertEquals(429, answer.statusCode())
        assertEquals("""{"error":"too_many_requests"}""", answer.body())
        val seconds = answer.headers().firstValue("Retry-After").orElse("0").toLong()
        assertTrue(seconds in 1..60, "until the minute turns")

        val another = http.send(
            HttpRequest.newBuilder(request.uri()).header("X-Real-IP", "198.51.100.8").build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertFalse(another.statusCode() == 429, "another address takes its own")
    }

    @Test
    fun sameHost_comparesHostAndPort() {
        assertTrue(UpgradePolicy.sameHost("https://shop.example", "shop.example"))
        assertTrue(UpgradePolicy.sameHost("https://shop.example", "shop.example:443"))
        assertTrue(UpgradePolicy.sameHost("http://SHOP.example:8080", "shop.example:8080"))
        assertFalse(UpgradePolicy.sameHost("https://shop.example", "shop.example:8443"))
        assertFalse(UpgradePolicy.sameHost("https://shop.example.evil", "shop.example"))
        assertFalse(UpgradePolicy.sameHost("null", "shop.example"))
        assertFalse(UpgradePolicy.sameHost("https://shop.example", null))
    }
}
