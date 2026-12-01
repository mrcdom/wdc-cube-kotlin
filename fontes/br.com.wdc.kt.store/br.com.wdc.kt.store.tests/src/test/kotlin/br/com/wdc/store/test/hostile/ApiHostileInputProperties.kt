package br.com.wdc.store.test.hostile

import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.purchase.PurchaseCriteria
import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria
import br.com.wdc.store.domain.user.UserCriteria
import br.com.wdc.store.persistence.rest.RepositoryApiRoutes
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
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * Every operation of the repository and transaction API, called with bodies, path ids and headers no client of this
 * project sends: the answer is never a server failure (5xx), and afterwards every table still reads.
 *
 * Without security, so that every write is open to the request and its body is read to the end.
 */
class ApiHostileInputProperties {

    companion object {
        private val env = RestTestEnvironment("wedocode-store-hostile-api")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        private val HTTP: HttpClient = HttpClient.newHttpClient()

        /** Every operation the API documents: the method and the path. */
        private val OPERATIONS: List<Pair<String, String>> by lazy {
            val paths = JsonParser.parseString(RepositoryApiRoutes.create().openApiJson!!).asJsonObject.getAsJsonObject("paths")
            paths.entrySet()
                .filter { it.key.startsWith("/api/repo/") || it.key.startsWith("/api/tx/") }
                .flatMap { (path, methods) -> methods.asJsonObject.keySet().map { it.uppercase() to path } }
        }

        /** A value of each JSON type, and texts no field of this API reads. */
        private val WRONG_VALUES = listOf(
            "true", "false", "0", "-1", "1.5", "1e400", "1e20", "\"\"", "\"x\"", "\"2026-13-45T99:00:00Z\"",
            "\"+10000-01-01T00:00:00Z\"", "\"1\"", "[]", "[1]", "{}", "{\"id\":\"x\"}", "null",
        )

        /** The fields each entity is written with. */
        private val FIELDS = mapOf(
            "product" to listOf("id", "name", "price", "description", "image"),
            "user" to listOf("id", "userName", "password", "name", "roles"),
            "purchase" to listOf("id", "buyDate", "user", "items"),
            "purchase-item" to listOf("id", "amount", "price", "purchase", "product"),
        )
    }

    private class Call(val operation: Int, val id: String, val body: String, val txId: String?, val requestId: String?) {
        val method: String get() = OPERATIONS[operation % OPERATIONS.size].first
        val path: String get() = OPERATIONS[operation % OPERATIONS.size].second

        override fun toString(): String {
            val shown = if (body.length > 300) body.substring(0, 300) + "…(${body.length})" else body
            return "$method ${path.replace("{id}", id)} tx=$txId request=$requestId $shown"
        }
    }

    private fun send(method: String, path: String, body: String?, headers: Map<String, String> = emptyMap()): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:${env.port}$path")).header("Content-Type", "application/json")
        headers.forEach { (name, value) -> builder.header(name, value) }
        val publisher = if (body == null) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofString(body)
        builder.method(method, if (method == "GET") HttpRequest.BodyPublishers.noBody() else publisher)
        val request = builder.build()
        return try {
            HTTP.send(request, HttpResponse.BodyHandlers.ofString())
        } catch (_: java.io.IOException) {
            // The server may answer a call before reading its whole (huge) body, and close the connection; a call
            // that finds that connection in the client's pool gets no bytes. Not an answer: sent again, on a new one.
            HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
        }
    }

    private suspend fun everyTableReads() {
        // whatever was accepted, every table still reads, through the API (the default shapes and the own fields)
        env.productRepo.fetch(ProductCriteria())
        env.userRepo.fetch(UserCriteria())
        env.purchaseRepo.fetch(PurchaseCriteria())
        env.purchaseItemRepo.fetch(PurchaseItemCriteria())
        for (entity in FIELDS.keys) {
            val response = send("POST", "/api/repo/$entity/fetch", "{}")
            if (response.statusCode() != 200) fail("$entity no longer reads: ${response.statusCode()} ${response.body()}")
        }
    }

    @Test
    fun neverAServerFailure_andTheTablesStillRead() {
        runBlocking {
            checkAll(PropTestConfig(iterations = HostileJson.TRIES), calls) { calls ->
                env.resetDatabase()
                for (call in calls) {
                    val path = call.path.replace("{id}", URLEncoder.encode(call.id, StandardCharsets.UTF_8))
                    val headers = LinkedHashMap<String, String>()
                    headers["X-Client-Id"] = "hostile-client"
                    call.txId?.let { headers["X-Tx-Id"] = it }
                    call.requestId?.let { headers["X-Request-Id"] = it }
                    val response = send(call.method, path, call.body, headers)
                    if (response.statusCode() >= 500) fail("$call\n  -> ${response.statusCode()} ${response.body()}")
                }
                // a transaction a call left open must not hold the checks back
                send("POST", "/api/tx/rollback", "{}", mapOf("X-Client-Id" to "hostile-client", "X-Tx-Id" to "hostile-tx"))
                everyTableReads()
            }
        }
    }

    /**
     * Every field of every entity written through the API, with each value of the wrong type: what the generated calls
     * may take hundreds of tries to hit, each one on its own. The id is that of a row the seed holds, so an update
     * reads its body to the end.
     */
    @Test
    fun everyFieldWithEveryWrongValue_isNeverAServerFailure() {
        runBlocking {
            env.resetDatabase()
            val failures = ArrayList<String>()
            for ((entity, fields) in FIELDS) {
                for (operation in listOf("insert", "update")) {
                    for (field in fields) {
                        for (value in WRONG_VALUES) {
                            val body = if (field == "id") "{\"id\":$value}" else "{\"id\":1,\"$field\":$value}"
                            val path = "/api/repo/$entity/$operation"
                            val response = send("POST", path, body)
                            if (response.statusCode() >= 500) failures += "POST $path $body -> ${response.statusCode()} ${response.body()}"
                        }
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

    // header values the HTTP client sends: printable ASCII
    private val txIds: Arb<String?> = Arb.element(null, null, null, "hostile-tx", "no-such-tx", "", "a b", "x".repeat(200), "../x", "%00")

    private val requestIds: Arb<String?> = Arb.element(null, null, "r1", "r1", "r2", "", "x".repeat(200), "a b;c")

    private val calls: Arb<List<Call>> = Arb.list(
        arbitrary { Call(Arb.int(0..1000).bind(), ids.bind(), HostileJson.bodies.bind(), txIds.bind(), requestIds.bind()) },
        1..4,
    )
}
