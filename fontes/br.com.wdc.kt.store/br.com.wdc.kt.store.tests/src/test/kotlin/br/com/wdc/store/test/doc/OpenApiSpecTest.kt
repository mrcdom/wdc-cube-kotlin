package br.com.wdc.store.test.doc

import br.com.wdc.framework.codegen.GenerateOpenApi
import br.com.wdc.framework.rest.action.ApiTasks
import br.com.wdc.store.api.StoreApi
import br.com.wdc.store.api.rest.StoreApiRoutes
import br.com.wdc.store.scripts.codegen.StoreCodegen
import br.com.wdc.store.test.util.NeverScheduled
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * The OpenAPI description keeps telling the truth: it is valid JSON, it does not point to what does not exist, and the
 * routes it documents are the ones the server serves — each action's, at its method and route, and the products'
 * images and the tasks a long action is followed at —, and nothing else.
 */
class OpenApiSpecTest {

    companion object {
        private val env = RestTestEnvironment("wedocode-store-rest-openapi")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        private val REF = Regex("\"\\\$ref\"\\s*:\\s*\"#/components/(schemas|parameters)/([^\"]+)\"")

        /** The route of the products' images, as the document writes it. */
        private const val IMAGE = "GET /image/product/{productId}.png"

        /** The operations of the tasks a long action is followed at, with the security of the action they follow. */
        private val TASKS = listOf("GET /tasks/{task}", "DELETE /tasks/{task}")
    }

    /** The routes as the environment's server builds them: with the tasks a long action is followed at. */
    private fun api(context: String? = null) = StoreApiRoutes.create(context, tasks = ApiTasks(NeverScheduled))

    /** The API document as the environment's server builds it. */
    private fun json(): String = api().openApiJson!!

    private fun spec(): JsonObject = JsonParser.parseString(json()).asJsonObject

    private fun paths(): JsonObject = spec().getAsJsonObject("paths")

    /** Every operation of the document, as `"GET /products/{productId}"` (under the server `/api`), with its own `security`. */
    private fun operations(): Map<String, JsonObject> =
        paths().entrySet().flatMap { (path, item) ->
            item.asJsonObject.entrySet().filter { (key, _) -> key != "servers" }
                .map { (method, operation) -> "${method.uppercase()} $path" to operation.asJsonObject }
        }.toMap()

    /** An action's operation: its route, under the document's server. */
    private fun nameOf(method: Any, route: String) = "$method $route"

    private fun send(path: String): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:${env.port}$path")).GET().build()
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
    }

    /**
     * The contract is committed (`docs/openapi.json`): every change to the API — an action, a field, a failure — shows
     * in a diff and is accepted on purpose, with `./gradlew :store-tests:test --tests "*OpenApiSpecTest*" -PacceptOpenApi`.
     */
    @Test
    fun theCommittedContract_matchesTheCode() {
        val document = GenerateOpenApi.render(StoreCodegen.openApi(api()))
        if (System.getProperty("store.test.openapi.accept") == "true") document.write() else document.assertFresh()
    }

    @Test
    fun isValidJson_withTheOpenApiSections() {
        val spec = spec()
        assertEquals("3.0.3", spec.get("openapi").asString)
        assertTrue(spec.has("info"))
        assertTrue(spec.has("paths"))
        assertTrue(spec.has("components"))
    }

    @Test
    fun isServedPublicly_atOpenapiJson() {
        val response = send("/openapi.json")
        assertEquals(200, response.statusCode())
        assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("application/json"))
        assertEquals(JsonParser.parseString(json()), JsonParser.parseString(response.body()))
    }

    @Test
    fun everyReferencePointsToSomethingThatExists() {
        val components = spec().getAsJsonObject("components")
        val references = REF.findAll(json()).map { it.groupValues[1] to it.groupValues[2] }.toSet()
        assertTrue(references.isNotEmpty(), "the actions' structures are referenced")
        val broken = references.filterNot { (kind, name) -> components.getAsJsonObject(kind)?.has(name) == true }
        assertEquals(emptyList<Pair<String, String>>(), broken)
    }

    @Test
    fun documentsEachActionAndTheImage_andNothingElse() {
        // from the contracts, not from a list written here: a fixed list would age together with the document
        val served = StoreApi.ALL.map { nameOf(it.method, it.route) } + IMAGE + TASKS
        assertEquals(served.sorted(), operations().keys.sorted())
    }

    @Test
    fun aPublicOperation_needsNoToken_andEveryOtherOne_does() {
        val public = StoreApi.ALL.filter { it.public }.map { nameOf(it.method, it.route) }.toSet() + IMAGE
        assertTrue(spec().get("security") == null, "the security is each operation's")
        for ((name, operation) in operations()) {
            val security = operation.get("security")
            val needsToken = security != null && security.isJsonArray && !security.asJsonArray.isEmpty
            assertEquals(name !in public, needsToken, name)
        }
    }

    @Test
    fun theActionsAnswerUnderTheServerApi_andTheImageSaysItsOwn() {
        assertEquals("/api", spec().getAsJsonArray("servers")[0].asJsonObject.get("url").asString)
        val image = paths().getAsJsonObject(IMAGE.removePrefix("GET "))
        assertEquals("/", image.getAsJsonArray("servers")[0].asJsonObject.get("url").asString)
    }

    @Test
    fun underADeployedContext_everyRouteAndTheDocumentAreUnderIt() {
        val api = api("native")
        val spec = JsonParser.parseString(api.openApiJson!!).asJsonObject
        assertEquals("/native/api", spec.getAsJsonArray("servers")[0].asJsonObject.get("url").asString)
        val image = spec.getAsJsonObject("paths").getAsJsonObject("/native" + IMAGE.removePrefix("GET "))
        assertEquals("/", image.getAsJsonArray("servers")[0].asJsonObject.get("url").asString)
        // the same operations, under the context's server
        assertEquals(paths().keySet().map { if (it.startsWith("/image")) "/native$it" else it }.toSet(), spec.getAsJsonObject("paths").keySet())
        val server = api.createServer().start("127.0.0.1", 0)
        try {
            fun get(path: String) = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI("http://127.0.0.1:${server.port()}$path")).GET().build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(200, get("/native/openapi.json").statusCode())
            val unknown = get("/native/api/nothing")
            assertEquals(404, unknown.statusCode())
            assertTrue("\"api.NOT_FOUND\"" in unknown.body(), unknown.body())
        } finally {
            server.stop()
        }
    }

    @Test
    fun eachParameterIsListedOnce() {
        for ((name, operation) in operations()) {
            val parameters = operation.getAsJsonArray("parameters") ?: continue
            val keys = parameters.map { it.asJsonObject.let { p -> p.get("in").asString + " " + p.get("name").asString } }
            assertEquals(keys.distinct(), keys, "$name lists a parameter twice")
        }
    }

    @Test
    fun everyFailureHasTheErrorBody_andEverySuccessItsServerTiming() {
        for ((name, operation) in operations()) {
            if (name == IMAGE) continue
            for ((status, response) in operation.getAsJsonObject("responses").entrySet()) {
                val answer = response.asJsonObject
                if (status.startsWith("2")) {
                    assertTrue(answer.getAsJsonObject("headers")?.has("Server-Timing") == true, "$name $status has no Server-Timing")
                } else {
                    val schema = answer.getAsJsonObject("content").getAsJsonObject("application/json").getAsJsonObject("schema")
                    assertEquals("#/components/schemas/ApiErrorBody", schema.get("\$ref").asString, "$name $status")
                }
            }
        }
    }

    @Test
    fun aBoundedParameter_saysItsBounds() {
        val limit = operations().getValue("GET /products").getAsJsonArray("parameters")
            .map { it.asJsonObject }.single { it.get("name").asString == "limit" }.getAsJsonObject("schema")
        assertEquals(1, limit.get("minimum").asInt)
        assertEquals(1000, limit.get("maximum").asInt)
    }
}
