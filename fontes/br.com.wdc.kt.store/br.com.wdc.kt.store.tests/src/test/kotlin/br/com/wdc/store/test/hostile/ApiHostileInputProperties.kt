package br.com.wdc.store.test.hostile

import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.purchase.PurchaseCriteria
import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria
import br.com.wdc.store.domain.user.UserCriteria
import br.com.wdc.store.api.rest.StoreApiRoutes
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import com.google.gson.JsonParser
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import kotlin.test.fail
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * Every operation of the API — the actions and the products' images —, called with bodies, path ids and headers no
 * client of this project sends: the answer is never a server failure (5xx), and afterwards every table still reads.
 *
 * Signed in, so that every action reads its request to the end.
 */
class ApiHostileInputProperties {

    companion object {
        private val limitBefore = StoreConfig.authRequestsPerMinute

        init {
            // without the per-address limit: the calls include the session's actions, and under it most would be a
            // 429 that never reads the body
            StoreConfig.Internals.setAuthRequestsPerMinute(0)
        }

        private val env = RestTestEnvironment("wedocode-store-hostile-api")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        @JvmStatic
        @AfterAll
        fun restoreLimit() = StoreConfig.Internals.setAuthRequestsPerMinute(limitBefore)

        private val HTTP: HttpClient = HttpClient.newHttpClient()

        private val PATH_PARAM = Regex("\\{[^}]+}")

        /** Every operation the API documents: the method and the path, under its server (the document's, or its own). */
        private val OPERATIONS: List<Pair<String, String>> by lazy {
            val document = JsonParser.parseString(StoreApiRoutes.openApi(tasks = false).toJson()).asJsonObject
            fun serverOf(servers: com.google.gson.JsonArray?) =
                servers?.firstOrNull()?.asJsonObject?.get("url")?.asString?.trimEnd('/').orEmpty()
            val base = serverOf(document.getAsJsonArray("servers"))
            document.getAsJsonObject("paths").entrySet().flatMap { (path, item) ->
                val server = item.asJsonObject.getAsJsonArray("servers")?.let { serverOf(it) } ?: base
                item.asJsonObject.keySet().filter { it != "servers" }.map { it.uppercase() to server + path }
            }
        }

        /** A value of each JSON type, and texts no field of this API reads. */
        private val WRONG_VALUES = listOf(
            "true", "false", "0", "-1", "1.5", "1e400", "1e20", "\"\"", "\"x\"", "\"2026-13-45T99:00:00Z\"",
            "\"+10000-01-01T00:00:00Z\"", "\"1\"", "[]", "[1]", "{}", "{\"id\":\"x\"}", "null",
        )
    }

    private class Call(val operation: Int, val id: String, val body: String, val requestId: String?) {
        val method: String get() = OPERATIONS[operation % OPERATIONS.size].first
        val path: String get() = OPERATIONS[operation % OPERATIONS.size].second

        override fun toString(): String {
            val shown = if (body.length > 300) body.substring(0, 300) + "…(${body.length})" else body
            return "$method ${path.replace(PATH_PARAM, id)} request=$requestId $shown"
        }
    }

    /** The token of a session of jdoe's: every action is open to the calls. */
    private fun token(): String {
        if (env.session == null) env.loginAs("jdoe")
        return env.session!!.accessToken!!
    }

    private fun send(method: String, path: String, body: String?, headers: Map<String, String> = emptyMap()): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:${env.port}$path"))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer ${token()}")
        headers.forEach { (name, value) -> builder.header(name, value) }
        val publisher = if (body == null) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofString(body)
        builder.method(method, if (method == "GET") HttpRequest.BodyPublishers.noBody() else publisher)
        // No retry: the server receives the whole body before it answers, so a connection it answered on stays good
        return HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    private suspend fun everyTableReads() {
        // whatever was accepted, every table still reads (the default shapes and the own fields)
        env.productRepo.fetch(ProductCriteria())
        env.userRepo.fetch(UserCriteria())
        env.purchaseRepo.fetch(PurchaseCriteria())
        env.purchaseItemRepo.fetch(PurchaseItemCriteria())
    }

    @Test
    fun neverAServerFailure_andTheTablesStillRead() {
        runBlocking {
            checkAll(PropTestConfig(iterations = HostileJson.TRIES), calls) { calls ->
                env.resetDatabase()
                env.logout()
                for (call in calls) {
                    val path = call.path.replace(PATH_PARAM, URLEncoder.encode(call.id, StandardCharsets.UTF_8))
                    val headers = LinkedHashMap<String, String>()
                    headers["X-Client-Id"] = "hostile-client"
                    call.requestId?.let { headers["X-Request-Id"] = it }
                    val response = send(call.method, path, call.body, headers)
                    if (response.statusCode() >= 500) fail("$call\n  -> ${response.statusCode()} ${response.body()}")
                }
                everyTableReads()
            }
        }
    }

    /**
     * Every operation with each value of the wrong type as its whole body, and as the value of a field: what the
     * generated calls may take hundreds of tries to hit, each one on its own. The ids are those of rows the seed holds.
     */
    @Test
    fun everyOperationWithEveryWrongValue_isNeverAServerFailure() {
        runBlocking {
            env.resetDatabase()
            env.logout()
            val failures = ArrayList<String>()
            for ((method, template) in OPERATIONS) {
                if (method == "GET") continue
                val path = template.replace(PATH_PARAM, "1")
                for (value in WRONG_VALUES) {
                    for (body in listOf(value, "{\"checkout\":$value}", "{\"credentials\":$value}", "{\"token\":$value}")) {
                        val response = send(method, path, body, mapOf("X-Client-Id" to "hostile-client"))
                        if (response.statusCode() >= 500) failures += "$method $path $body -> ${response.statusCode()} ${response.body()}"
                    }
                }
            }
            if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
            everyTableReads()
        }
    }

    private val ids: Arb<String> = Arb.choice(
        Arb.long(1L..6L).map(Long::toString),
        Arb.element("0", "-1", "abc", "1.5", "99999999999999999999", "9223372036854775807", " 1", "1e3", "null", "%00", "ç"),
    )

    private val requestIds: Arb<String?> = Arb.element(null, null, "r1", "r1", "r2", "", "x".repeat(200), "a b;c")

    private val calls: Arb<List<Call>> = Arb.list(
        arbitrary { Call(Arb.int(0..1000).bind(), ids.bind(), HostileJson.bodies.bind(), requestIds.bind()) },
        1..4,
    )
}
