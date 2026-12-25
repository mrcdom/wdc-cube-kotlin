package br.com.wdc.framework.rest

import br.com.wdc.framework.rest.security.BearerAuthenticator
import br.com.wdc.framework.rest.testing.RestTestServer
import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HttpOptionsTest {

    private fun api(block: RestApi.Builder.() -> Unit) = RestApi {
        block()
        get("/big") { _ -> mapOf("data" to "x".repeat(5000)) }
        get("/small") { _ -> mapOf("data" to "x") }
        post("/upload") { call -> call.bodyText().length }
    }

    @Test
    fun cors_anyOrigin_withPreflight() {
        RestTestServer(api { cors { anyOrigin(); maxAge = 3600 } }).use { server ->
            val response = server.client().header("Origin", "https://app.example").get("/small")
            assertEquals("*", response.header("Access-Control-Allow-Origin"))

            val preflight = server.client().send(
                "OPTIONS", "/small",
                extraHeaders = mapOf("Origin" to "https://app.example", "Access-Control-Request-Method" to "DELETE", "Access-Control-Request-Headers" to "X-Timezone"),
            )
            assertEquals(204, preflight.status)
            assertEquals("*", preflight.header("Access-Control-Allow-Origin"))
            assertEquals("3600", preflight.header("Access-Control-Max-Age"))
        }
    }

    @Test
    fun cors_preflightPassesProtectUnmatched() {
        // The browser sends the preflight without a credential; with protectUnmatched it used to fall as a nonexistent route and get 403.
        val secured = api {
            cors { anyOrigin() }
            security {
                authenticator = BearerAuthenticator { null }
                unauthenticatedStatus = 403
                protectUnmatched = true
            }
        }
        RestTestServer(secured).use { server ->
            val preflight = server.client().send(
                "OPTIONS", "/small",
                extraHeaders = mapOf("Origin" to "https://app.example", "Access-Control-Request-Method" to "GET", "Access-Control-Request-Headers" to "Authorization"),
            )
            assertEquals(204, preflight.status)
            assertEquals("*", preflight.header("Access-Control-Allow-Origin"))

            // An OPTIONS that doesn't look like a preflight stays protected, and the route still requires a credential.
            assertEquals(403, server.client().send("OPTIONS", "/small").status)
            assertEquals(403, server.client().header("Origin", "https://app.example").get("/small").status)
        }
    }

    @Test
    fun cors_restrictedOrigins() {
        RestTestServer(api { cors { allowOrigins("https://ok.example"); allowCredentials = true } }).use { server ->
            assertEquals("https://ok.example", server.client().header("Origin", "https://ok.example").get("/small").header("Access-Control-Allow-Origin"))
            assertNull(server.client().header("Origin", "https://evil.example").get("/small").header("Access-Control-Allow-Origin"))
        }
    }

    @Test
    fun cors_notAllowedOrigin_isAnsweredWithoutTheHeaders_notRefused() {
        RestTestServer(api { cors { allowOrigins("https://ok.example"); allowCredentials = true } }).use { server ->
            val response = server.client().header("Origin", "https://evil.example").get("/small")
            assertEquals(200, response.status)
            assertNull(response.header("Access-Control-Allow-Origin"))
            assertNull(response.header("Access-Control-Allow-Credentials"))

            val preflight = server.client().send(
                "OPTIONS", "/small",
                extraHeaders = mapOf("Origin" to "https://evil.example", "Access-Control-Request-Method" to "DELETE"),
            )
            assertNull(preflight.header("Access-Control-Allow-Origin"))
            assertNull(preflight.header("Access-Control-Allow-Methods"))
        }
    }

    @Test
    fun cors_sameOrigin_passesWhateverTheAllowedOrigins() {
        // a browser sends Origin on its own pages' module scripts and POSTs: the server's own origin is not CORS
        RestTestServer(api { cors { allowOrigins("https://ok.example"); allowCredentials = true } }).use { server ->
            val response = server.client().header("Origin", server.baseUrl).post("/upload", "abc")
            assertEquals(200, response.status)
            assertEquals("3", response.body)
            assertNull(response.header("Access-Control-Allow-Origin"))
        }
    }

    @Test
    fun cors_originsWithoutScheme_andWildcardSubdomains() {
        RestTestServer(api { cors { allowOrigins("ok.example", "https://*.apps.example", "http://localhost:3000", "tauri://localhost") } }).use { server ->
            fun allowOrigin(origin: String) = server.client().header("Origin", origin).get("/small").header("Access-Control-Allow-Origin")
            assertEquals("https://ok.example", allowOrigin("https://ok.example"))
            assertNull(allowOrigin("http://ok.example"), "no scheme means https")
            assertEquals("https://a.apps.example", allowOrigin("https://a.apps.example"))
            assertNull(allowOrigin("https://apps.example"), "the wildcard is for subdomains")
            assertEquals("http://localhost:3000", allowOrigin("http://localhost:3000"))
            assertNull(allowOrigin("http://localhost:3001"), "the port is part of the origin")
            assertEquals("tauri://localhost", allowOrigin("tauri://localhost"), "an app's own scheme, without a port")
            assertNull(allowOrigin("null"))
        }
    }

    @Test
    fun cors_theServersOwnOrigin_isItsHostAndPort_andOnlyThat() {
        // with every origin allowed, the headers tell a cross-origin request from one of the server's own
        RestTestServer(api { cors { anyOrigin() } }).use { server ->
            fun allowOrigin(origin: String) = server.client().header("Origin", origin).get("/small").header("Access-Control-Allow-Origin")
            assertNull(allowOrigin(server.baseUrl), "the server's own origin is not a CORS request")
            assertEquals("*", allowOrigin("http://127.0.0.1:${server.port - 1}"), "another port is another origin")
            assertEquals("*", allowOrigin("http://localhost:${server.port}"), "and so is another host on the same port")
            assertEquals("*", allowOrigin("http://127.0.0.1"), "without a port, the origin is on the scheme's own")
        }
    }

    @Test
    fun cors_aWildcardIsOnlyForHttps_atItsDefaultPort() {
        for (origin in listOf("http://*.apps.example", "https://*.apps.example:8443", "https://*.apps.example:443")) {
            val refused = assertFailsWith<IllegalArgumentException>(origin) {
                RestTestServer(api { cors { allowOrigins(origin) } }).close()
            }
            assertTrue("only for https" in refused.message.orEmpty(), "the refusal says why: ${refused.message}")
        }
    }

    @Test
    fun cors_anEntryThatIsNoOrigin_isRefusedAtTheStart_sayingWhy() {
        for (entry in listOf("https://x/", "https://x/admin", "https://u@x", "https://x?a=1", "https://x#f", "x y", "://")) {
            val refused = assertFailsWith<IllegalArgumentException>(entry) {
                RestTestServer(api { cors { allowOrigins(entry) } }).close()
            }
            assertTrue("Not a valid origin" in refused.message.orEmpty(), "the refusal says why: ${refused.message}")
        }
        // a wildcard with a path is told about the path, not about the wildcard
        assertTrue("no path" in Cors.refusalOf("*.example.com/app").orEmpty(), Cors.refusalOf("*.example.com/app"))
        assertNull(Cors.refusalOf("https://x:8443"))
        assertNull(Cors.refusalOf("x.example"))
    }

    @Test
    fun cors_everyAnswerVariesByOrigin_unlessAnyOriginMayReadIt() {
        RestTestServer(api { cors { allowOrigins("https://ok.example") } }).use { server ->
            // a shared cache keeps the copy asked without Origin apart from the one an allowed page asks for
            assertEquals("Origin", server.client().get("/small").header("Vary"))
            assertEquals("Origin", server.client().header("Origin", "https://evil.example").get("/small").header("Vary"))
            assertEquals("Origin", server.client().header("Origin", "https://ok.example").get("/small").header("Vary"))
            assertEquals("Origin", server.client().header("Origin", server.baseUrl).get("/small").header("Vary"))
        }
        RestTestServer(api { cors { anyOrigin() } }).use { server ->
            assertNull(server.client().header("Origin", "https://a.example").get("/small").header("Vary"))
        }
    }

    @Test
    fun cors_aPreflightIsKeptTenMinutes_unlessSaidOtherwise() {
        RestTestServer(api { cors { anyOrigin() } }).use { server ->
            val preflight = server.client().send(
                "OPTIONS", "/small",
                extraHeaders = mapOf("Origin" to "https://app.example", "Access-Control-Request-Method" to "GET"),
            )
            assertEquals("600", preflight.header("Access-Control-Max-Age"))
        }
    }

    @Test
    fun cors_aWildcardReachesSubdomainsOnly_andTheDefaultPortMayBeWritten() {
        RestTestServer(api { cors { allowOrigins("https://*.apps.example", "https://ok.example") } }).use { server ->
            fun allowOrigin(origin: String) = server.client().header("Origin", origin).get("/small").header("Access-Control-Allow-Origin")
            assertEquals("https://a.b.apps.example", allowOrigin("https://a.b.apps.example"))
            assertNull(allowOrigin("https://evilapps.example"), "a name that merely ends like the domain is not its subdomain")
            assertNull(allowOrigin("https://apps.example.evil.test"))
            assertNull(allowOrigin("http://a.apps.example"), "the scheme is part of the origin")
            assertNull(allowOrigin("https://a.apps.example:8443"), "and so is the port")

            assertEquals("https://ok.example:443", allowOrigin("https://ok.example:443"), "the scheme's own port, written out")
            assertNull(allowOrigin("https://ok.example:8443"))
            assertNull(allowOrigin("https://ok.example.evil.test"))
        }
    }

    @Test
    fun cors_thePreflightAnswersWhatWasAsked_andCredentialsGoOnlyWhenAllowed() {
        fun preflight(server: RestTestServer, vararg asked: Pair<String, String>) =
            server.client().send("OPTIONS", "/small", extraHeaders = mapOf("Origin" to "https://ok.example", *asked))

        RestTestServer(api { cors { allowOrigins("https://ok.example"); allowCredentials = true; maxAge = 0 } }).use { server ->
            val both = preflight(server, "Access-Control-Request-Method" to "DELETE", "Access-Control-Request-Headers" to "X-Timezone")
            assertEquals("GET, POST, PUT, PATCH, DELETE, OPTIONS", both.header("Access-Control-Allow-Methods"), "the methods the server takes, not the one asked")
            assertEquals("X-Timezone", both.header("Access-Control-Allow-Headers"))
            assertEquals("0", both.header("Access-Control-Max-Age"), "zero is an age too: do not cache")
            assertEquals("true", both.header("Access-Control-Allow-Credentials"))

            val methodOnly = preflight(server, "Access-Control-Request-Method" to "PUT")
            assertEquals("GET, POST, PUT, PATCH, DELETE, OPTIONS", methodOnly.header("Access-Control-Allow-Methods"))
            assertNull(methodOnly.header("Access-Control-Allow-Headers"))
            assertEquals("0", methodOnly.header("Access-Control-Max-Age"))

            assertEquals("true", server.client().header("Origin", "https://ok.example").get("/small").header("Access-Control-Allow-Credentials"))
        }
        RestTestServer(api { cors { allowOrigins("https://ok.example") } }).use { server ->
            val answer = preflight(server, "Access-Control-Request-Method" to "PUT")
            assertEquals("https://ok.example", answer.header("Access-Control-Allow-Origin"))
            assertEquals("600", answer.header("Access-Control-Max-Age"), "ten minutes unless one is configured")
            assertNull(answer.header("Access-Control-Allow-Credentials"))
        }
        // reflecting the caller's origin is how "any origin" goes with credentials
        RestTestServer(api { cors { reflectClientOrigin = true; allowCredentials = true } }).use { server ->
            val response = server.client().header("Origin", "https://anywhere.example").get("/small")
            assertEquals("https://anywhere.example", response.header("Access-Control-Allow-Origin"))
            assertEquals("true", response.header("Access-Control-Allow-Credentials"))
        }
        // and CORS turned on with nothing allowed is a mistake in the configuration
        assertFailsWith<IllegalArgumentException> { RestTestServer(api { cors { } }).close() }
    }

    @Test
    fun cors_anyOriginWithCredentials_isAConfigurationError() {
        assertFailsWith<IllegalArgumentException> {
            RestTestServer(api { cors { anyOrigin(); allowCredentials = true } }).close()
        }
    }

    @Test
    fun gzip_aboveTheMinimumSize() {
        RestTestServer(api { compression { minSize = 2048 } }).use { server ->
            val big = server.client().header("Accept-Encoding", "gzip").get("/big")
            assertEquals("gzip", big.header("Content-Encoding"))
            val text = GZIPInputStream(ByteArrayInputStream(big.bytes)).readBytes().decodeToString()
            assertEquals(5000 + """{"data":""}""".length, text.length)

            assertNull(server.client().header("Accept-Encoding", "gzip").get("/small").header("Content-Encoding"))
        }
    }

    @Test
    fun maxRequestSize_refusesLargerBodies() {
        RestTestServer(api { maxRequestSize = 1000 }).use { server ->
            assertEquals("500", server.client().post("/upload", "y".repeat(500)).body)
            assertEquals(413, server.client().post("/upload", "y".repeat(5000)).status)
        }
    }

    @Test
    fun maxRequestSize_staysA413_besideAServerThatAnswersEveryOtherFailureWith500() {
        // a backend that answers what nothing else took with a 500 of its own, as an application's server does
        val server = RestTestServer(api { maxRequestSize = 1000 }) { config ->
            config.routes.exception(Exception::class.java) { _, ctx -> ctx.status(500).result("server failed") }
        }
        server.use {
            assertEquals(413, it.client().post("/upload", "y".repeat(5000)).status)
        }
    }

    @Test
    fun aNameAddedToVary_goesAfterWhatIsThere_once_whateverItsCase() {
        assertEquals("Origin, Accept-Encoding", Cors.varyWith("Origin", "Accept-Encoding"))
        assertEquals("Accept-Encoding", Cors.varyWith(null, "Accept-Encoding"))
        assertEquals("Origin, accept-encoding", Cors.varyWith("Origin, accept-encoding", "Accept-Encoding"))
    }

    @Test
    fun aPageWithNoOrigin_getsNoCorsAnswer_evenWhenAnyOriginMayRead() {
        val api = RestApi { cors { anyOrigin() }; get("/plain", public = true) { _ -> "ok" } }
        RestTestServer(api).use { server ->
            val answer = server.client().header("Origin", "null").get("/plain")
            assertEquals(200, answer.status)
            assertNull(answer.header("Access-Control-Allow-Origin"))
        }
    }
}
