package br.com.wdc.framework.rest.openapi

import br.com.wdc.framework.api.doc.ApiDoc
import br.com.wdc.framework.rest.RestApi
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.annotations.SerializedName
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the document says beyond the list of routes: its header, each operation's details and the field examples. */
class OpenApiDocumentDetailsTest {

    enum class Speed { @SerializedName("std") STANDARD, EXPRESS }

    class Line(
        @ApiDoc("Unit price", example = "9.90") val price: BigDecimal,
        @ApiDoc("Gift wrapped", example = "true") val gift: Boolean,
        @ApiDoc("Discount", example = "none") val discount: Double?,
        @SerializedName("kind") val speed: Speed,
        val labels: Array<String>,
        val stock: Map<String, Int>,
    )

    private val api = RestApi {
        openApi {
            title = "Orders"
            version = "2.3.0"
            description = "The orders API"
            servers += "https://api.example.com"
            tag("Order", "Orders and their lines")
            info["contact"] = mapOf("name" to "Support")
            raw["x-audience"] = "partners"
        }
        get("/orders/{id}", doc = {
            operationId = "getOrder"
            deprecated = true
            query(
                name = "expand",
                required = true,
            )
            query(
                name = "page",
                type = Int::class.java,
            )
            header("X-Trace")
            response(
                status = 200,
                description = "The order",
            )
            response(404)
        }) { _ -> null }
        post("/orders", doc = {
            tags("Order", "Order")
            body(
                schema = mapOf("type" to "object"),
                required = false,
                contentType = "application/xml",
            )
        }) { _ -> null }
        put("/orders/{id}/lines", doc = { accepts<Line>() }) { _ -> null }
        group("/stock", tags = listOf("Stock")) {
            get("/levels") { _ -> null }
        }
        get("/ping") { _ -> null }
    }

    private val bare = RestApi {
        openApi()
        get("/ping") { _ -> null }
    }

    private fun spec(api: RestApi): JsonObject = JsonParser.parseString(api.openApiJson).asJsonObject

    private fun operation(path: String, verb: String): JsonObject = spec(api).getAsJsonObject("paths").getAsJsonObject(path).getAsJsonObject(verb)

    @Test
    fun header_servers_tags_andRawKeys_goOutOnlyWhenGiven() {
        val spec = spec(api)
        val info = spec.getAsJsonObject("info")
        assertEquals("Orders", info["title"].asString)
        assertEquals("2.3.0", info["version"].asString)
        assertEquals("The orders API", info["description"].asString)
        assertEquals("Support", info.getAsJsonObject("contact")["name"].asString)
        assertEquals(listOf("https://api.example.com"), spec.getAsJsonArray("servers").map { it.asJsonObject["url"].asString })
        assertEquals("partners", spec["x-audience"].asString)

        // the declared tag with its description, then the tags only the routes name
        val tags = spec.getAsJsonArray("tags").map { it.asJsonObject }
        assertEquals(listOf("Order", "Stock"), tags.map { it["name"].asString })
        assertEquals("Orders and their lines", tags[0]["description"].asString)
        assertFalse(tags[1].has("description"))

        // no security configured: the document asks for no credential
        assertFalse(spec.has("security"))

        val plain = spec(bare)
        assertEquals("API", plain.getAsJsonObject("info")["title"].asString)
        assertEquals("1.0.0", plain.getAsJsonObject("info")["version"].asString)
        assertFalse(plain.getAsJsonObject("info").has("description"))
        assertFalse(plain.has("servers"))
        assertFalse(plain.has("tags"))
        assertFalse(plain.has("x-audience"))
    }

    @Test
    fun operation_idDeprecationParametersBodyAndResponses() {
        val get = operation("/orders/{id}", "get")
        assertEquals("getOrder", get["operationId"].asString)
        assertTrue(get["deprecated"].asBoolean)
        val params = get.getAsJsonArray("parameters").map { it.asJsonObject }
        assertEquals(
            listOf("id path true", "expand query true", "page query null", "X-Trace header null"),
            params.map { "${it["name"].asString} ${it["in"].asString} ${it["required"]?.asBoolean}" },
        )
        // false is the specification's default: an optional parameter does not say it
        assertEquals("string", params[0].getAsJsonObject("schema")["type"].asString)
        assertEquals("integer", params[2].getAsJsonObject("schema")["type"].asString)
        val responses = get.getAsJsonObject("responses")
        assertEquals(setOf("200", "404"), responses.keySet())
        assertEquals("The order", responses.getAsJsonObject("200")["description"].asString)
        assertEquals("Not Found", responses.getAsJsonObject("404")["description"].asString)
        assertFalse(responses.getAsJsonObject("200").has("content"))

        val post = operation("/orders", "post")
        assertEquals(listOf("Order"), post.getAsJsonArray("tags").map { it.asString })
        assertFalse(post.getAsJsonObject("requestBody")["required"].asBoolean)
        assertEquals(setOf("application/xml"), post.getAsJsonObject("requestBody").getAsJsonObject("content").keySet())

        val put = operation("/orders/{id}/lines", "put")
        assertTrue(put.getAsJsonObject("requestBody")["required"].asBoolean)
        assertEquals(setOf("application/json"), put.getAsJsonObject("requestBody").getAsJsonObject("content").keySet())

        // a route with no documentation: the verb and the path, and nothing it did not say
        val ping = operation("/ping", "get")
        assertEquals("GET /ping", ping["summary"].asString)
        assertEquals("""{"200":{"description":"OK"}}""", ping.getAsJsonObject("responses").toString())
        for (key in listOf("operationId", "deprecated", "parameters", "requestBody", "tags", "description", "security")) {
            assertFalse(ping.has(key), key)
        }
        assertEquals(listOf("Stock"), operation("/stock/levels", "get").getAsJsonArray("tags").map { it.asString })
    }

    @Test
    fun schema_examplesInTheFieldsType_enumWireNames_arraysAndMaps() {
        val line = spec(api).getAsJsonObject("components").getAsJsonObject("schemas").getAsJsonObject("Line").getAsJsonObject("properties")
        assertEquals(setOf("price", "gift", "discount", "kind", "labels", "stock"), line.keySet())

        val price = line.getAsJsonObject("price")
        assertEquals("Unit price", price["description"].asString)
        assertTrue(price["example"].asJsonPrimitive.isNumber)
        assertEquals(BigDecimal("9.90"), price["example"].asBigDecimal)
        val gift = line.getAsJsonObject("gift")
        assertTrue(gift["example"].asJsonPrimitive.isBoolean)
        assertTrue(gift["example"].asBoolean)
        // an example that is no number stays as written
        val discount = line.getAsJsonObject("discount")
        assertEquals("number", discount["type"].asString)
        assertTrue(discount["example"].asJsonPrimitive.isString)
        assertEquals("none", discount["example"].asString)

        assertEquals(listOf("std", "EXPRESS"), line.getAsJsonObject("kind").getAsJsonArray("enum").map { it.asString })
        assertEquals("array", line.getAsJsonObject("labels")["type"].asString)
        assertEquals("string", line.getAsJsonObject("labels").getAsJsonObject("items")["type"].asString)
        assertEquals("object", line.getAsJsonObject("stock")["type"].asString)
        assertEquals("integer", line.getAsJsonObject("stock").getAsJsonObject("additionalProperties")["type"].asString)
    }
}
