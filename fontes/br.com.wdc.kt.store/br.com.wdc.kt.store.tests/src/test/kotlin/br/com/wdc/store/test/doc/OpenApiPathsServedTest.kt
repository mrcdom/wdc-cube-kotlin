package br.com.wdc.store.test.doc

import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * Every operation the committed contract (`docs/openapi.json`) documents is served at that path, with that method,
 * and answers only statuses the contract documents for it: comparing the document with the code that writes it
 * cannot tell a path both get wrong, nor a status neither mentions.
 */
class OpenApiPathsServedTest {

    companion object {
        private val env = RestTestEnvironment("wedocode-store-rest-openapi-served")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        /** The code of the server's answer to a route it does not have. */
        private const val UNKNOWN_ROUTE = "\"api.NOT_FOUND\""
    }

    @Test
    fun everyDocumentedOperation_isServed_andAnswersADocumentedStatus() {
        val spec = JsonParser.parseString(Files.readString(Path.of("../../../docs/openapi.json").toAbsolutePath().normalize()))
            .asJsonObject
        val apiServer = spec.serverUrl()
        env.loginAs("admin")
        val adminToken = env.session!!.accessToken
        env.logout()
        val http = HttpClient.newHttpClient()
        // what a route the server does not have answers, which tells it from an action's own 404
        val unknown = http.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:${env.port}$apiServer/nothing")).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(404, unknown.statusCode())
        assertTrue(UNKNOWN_ROUTE in unknown.body(), unknown.body())
        val missing = mutableListOf<String>()
        val undocumented = mutableListOf<String>()

        // without a token, and signed in (so the request itself is judged)
        for (token in listOf(null, adminToken)) {
            for ((path, value) in spec.getAsJsonObject("paths").entrySet()) {
                val item = value.asJsonObject
                // the products' image names its own server
                val server = item.serverUrl() ?: apiServer!!
                val url = "http://127.0.0.1:${env.port}${server.removeSuffix("/")}" +
                    path.replace(Regex("\\{[^}]+}"), DBReset.COFFEE_MAKER_ID.toString())
                for ((method, operation) in item.entrySet()) {
                    if (method == "servers") continue
                    val request = HttpRequest.newBuilder(URI.create(url))
                        .header("Content-Type", "application/json")
                        .method(
                            method.uppercase(),
                            if (method == "get") HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofString("{}"),
                        )
                        .apply { token?.let { header("Authorization", "Bearer $it") } }
                        .build()
                    val response = http.send(request, HttpResponse.BodyHandlers.ofString())
                    val status = response.statusCode()
                    val call = "${method.uppercase()} $path${if (token == null) "" else " (signed in)"} -> $status"
                    // a 404 of a route the server does not have says so in its code; an action's own says its own
                    if (status == 405 || (status == 404 && UNKNOWN_ROUTE in response.body())) {
                        missing += "$call ${response.body()}"
                        continue
                    }
                    val documented = operation.asJsonObject.getAsJsonObject("responses")
                    if (!documented.has(status.toString())) undocumented += "$call (documented: ${documented.keySet()})"
                }
            }
        }

        assertEquals(emptyList(), missing, "documented but not served")
        assertEquals(emptyList(), undocumented, "answered with a status the contract does not document")
    }

    private fun JsonObject.serverUrl(): String? = getAsJsonArray("servers")?.get(0)?.asJsonObject?.get("url")?.asString
}
