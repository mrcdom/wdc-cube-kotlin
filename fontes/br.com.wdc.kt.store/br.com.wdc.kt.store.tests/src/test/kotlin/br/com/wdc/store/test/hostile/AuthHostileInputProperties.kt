package br.com.wdc.store.test.hostile

import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.filter
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.util.Base64
import kotlin.test.fail
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * The sign-in endpoints called with bodies no client sends, and the repository API called with tokens nobody issued:
 * never a server failure (5xx), and a forged token never reads anything.
 */
class AuthHostileInputProperties {

    companion object {
        private val limitBefore = StoreConfig.authRequestsPerMinute

        init {
            // without the per-address limit: under it, most calls would be a 429 that never reads the body
            StoreConfig.Internals.setAuthRequestsPerMinute(0)
        }

        private val env = RestTestEnvironment("wedocode-store-hostile-auth", jwtSecret = "hostile-auth-secret-0123456789-0123456789")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        @JvmStatic
        @AfterAll
        fun restoreLimit() = StoreConfig.Internals.setAuthRequestsPerMinute(limitBefore)

        private val HTTP: HttpClient = HttpClient.newHttpClient()
        private val AUTH = listOf("/api/auth/challenge", "/api/auth/login", "/api/auth/resume", "/api/auth/refresh", "/api/auth/logout")

        private fun b64(json: String): String =
            Base64.getUrlEncoder().withoutPadding().encodeToString(json.toByteArray(StandardCharsets.UTF_8))
    }

    private fun post(path: String, body: String, authorization: String? = null): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:${env.port}$path")).header("Content-Type", "application/json")
        if (authorization != null) builder.header("Authorization", authorization)
        return HTTP.send(builder.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString())
    }

    @Test
    fun signIn_neverAServerFailure() {
        runBlocking {
            val signIns = arbitrary { AUTH[Arb.int(0 until AUTH.size).bind()] to HostileJson.bodies.bind() }
            checkAll(PropTestConfig(iterations = HostileJson.TRIES * 3), signIns) { (path, body) ->
                val response = post(path, body)
                if (response.statusCode() >= 500) {
                    fail("$path ${if (body.length > 200) body.substring(0, 200) + "…" else body}\n  -> ${response.statusCode()} ${response.body()}")
                }
            }
        }
    }

    @Test
    fun aForgedToken_readsNothing() {
        runBlocking {
            checkAll(PropTestConfig(iterations = HostileJson.TRIES * 3), authorizations) { authorization ->
                val response = try {
                    post("/api/repo/user/fetch", "{}", authorization)
                } catch (_: IllegalArgumentException) {
                    return@checkAll // not a header value the HTTP client sends
                }
                if (response.statusCode() >= 500 || response.statusCode() == 200) {
                    fail("Authorization: $authorization\n  -> ${response.statusCode()} ${response.body()}")
                }
            }
        }
    }

    private val authorizations: Arb<String> = Arb.choice(
        arbitrary {
            val header = Arb.element(
                "{\"alg\":\"none\",\"typ\":\"JWT\"}", "{\"alg\":\"HS256\",\"typ\":\"JWT\"}", "{\"alg\":\"RS256\"}", "{\"alg\":\"\"}", "{}",
            ).bind()
            val claims = Arb.element(
                "{\"sub\":\"1\",\"roles\":\"ADMIN\"}",
                "{\"sub\":\"1\",\"sid\":\"x\",\"exp\":99999999999}",
                "{\"sub\":1,\"usr\":\"admin\",\"sid\":\"00000000-0000-0000-0000-000000000000\",\"exp\":99999999999}",
                "{}", "[]", "null",
            ).bind()
            val signature = Arb.element("", "x", "AAAA", "-_-_", b64("signature")).bind()
            "Bearer ${b64(header)}.${b64(claims)}.$signature"
        },
        Arb.element(
            "", "Bearer", "Bearer ", "Bearer  ", "bearer x", "Basic YWRtaW46YWRtaW4=", "Bearer ...", "Bearer a.b",
            "Bearer a.b.c.d", "Bearer " + "A".repeat(20_000), "Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.",
        ),
        HostileJson.strings.filter { s -> s.all { it.code in 0x20..0x7e } }.map { "Bearer $it" },
    )
}
