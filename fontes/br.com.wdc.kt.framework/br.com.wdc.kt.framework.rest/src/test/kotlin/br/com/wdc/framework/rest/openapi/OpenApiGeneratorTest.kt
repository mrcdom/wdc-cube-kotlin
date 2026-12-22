package br.com.wdc.framework.rest.openapi

import br.com.wdc.framework.rest.RestApi
import br.com.wdc.framework.rest.security.BearerAuthenticator
import br.com.wdc.framework.rest.testing.RestTestServer
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import br.com.wdc.framework.api.doc.ApiDoc
import com.google.gson.annotations.SerializedName
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OpenApiGeneratorTest {

    enum class Status { ACTIVE, BLOCKED }

    data class Customer(val id: Long, val name: String, val birthday: LocalDate?, @SerializedName("credit_limit") val creditLimit: BigDecimal, val status: Status)

    data class SearchResponse<T>(val count: Int, val elements: List<T>)

    /** Two operations with nested types of the same simple name. */
    class CreateOrder { data class Response(val orderId: Long) }

    class CancelOrder { data class Response(val cancelled: Boolean) }

    /** An operation documented by its own types. */
    @ApiDoc("Lists the invoices\nOnly the session customer's.")
    class ListInvoices {
        data class Request(
            @ApiDoc("Customer of the invoices") val customerId: Long? = null,
            @ApiDoc("Invoice status") val status: String? = null,
            @ApiDoc("Page, starting at 0") val page: Int? = null,
        )

        @ApiDoc("An invoice")
        data class Response(
            @ApiDoc("Invoice number", example = "2024-0001") val number: String,
            @ApiDoc("Installments", example = "3") val installments: Int,
            @ApiDoc("Who pays") val customer: Customer,
        )
    }

    private val api = RestApi {
        security {
            authenticator = BearerAuthenticator { null }
            permitAll("GET /catalog/featured")
        }
        openApi {
            path = "/v3/api-docs"
            title = "Orders"
            tag("Customer", "Customers")
        }
        group("/customer", tags = listOf("Customer")) {
            get("/{id}", doc = {
                summary = "Fetches the customer"
                path("id", Long::class.java)
                query("full", Boolean::class.java)
                returns<Customer>(200)
                response(404)
            }) { _ -> null }
            post("/search", doc = {
                accepts<Map<String, String>>()
                returns<SearchResponse<Customer>>()
            }) { _ -> null }
        }
        post("/orders", doc = { returns<CreateOrder.Response>() }) { _ -> null }
        delete("/orders/{id}", doc = { returns<CancelOrder.Response>() }) { _ -> null }
        get("/customers/{customerId}/invoices", doc = {
            describedBy<ListInvoices>()
            pathOf<ListInvoices.Request>("customerId")
            queryOf<ListInvoices.Request>("status", "page")
            returns<List<ListInvoices.Response>>()
        }) { _ -> null }
        get("/catalog/featured") { _ -> null }
        get("/hidden", hidden = true) { _ -> null }
        get("/files/<path>", doc = { raw(mapOf("summary" to "by hand", "x-custom" to true)) }) { _ -> null }
    }

    private fun spec(): JsonObject = JsonParser.parseString(api.openApiJson).asJsonObject

    @Test
    fun everyRegisteredRoute_isDocumented_unlessHidden() {
        val paths = spec().getAsJsonObject("paths")
        assertEquals(setOf("/customer/{id}", "/customer/search", "/orders", "/orders/{id}", "/customers/{customerId}/invoices", "/catalog/featured", "/files/{path}"), paths.keySet())
        assertTrue(paths.getAsJsonObject("/customer/search").has("post"))
    }

    @Test
    fun parameters_fromThePath_andDeclared() {
        val op = spec().getAsJsonObject("paths").getAsJsonObject("/customer/{id}").getAsJsonObject("get")
        val params = op.getAsJsonArray("parameters").map { it.asJsonObject }
        assertEquals(listOf("id" to "path", "full" to "query"), params.map { it["name"].asString to it["in"].asString })
        assertEquals("int64", params[0].getAsJsonObject("schema")["format"].asString)
        assertEquals(listOf("Customer"), op.getAsJsonArray("tags").map { it.asString })

        val files = spec().getAsJsonObject("paths").getAsJsonObject("/files/{path}").getAsJsonObject("get")
        assertEquals("path", files.getAsJsonArray("parameters")[0].asJsonObject["name"].asString)
        assertEquals("by hand", files["summary"].asString)
        assertTrue(files["x-custom"].asBoolean)
    }

    @Test
    fun schemas_fromTheDtoClasses_withTheJsonNames() {
        val schemas = spec().getAsJsonObject("components").getAsJsonObject("schemas")
        val customer = schemas.getAsJsonObject("Customer").getAsJsonObject("properties")
        assertEquals(setOf("id", "name", "birthday", "credit_limit", "status"), customer.keySet())
        assertEquals("date", customer.getAsJsonObject("birthday")["format"].asString)
        assertEquals(listOf("ACTIVE", "BLOCKED"), customer.getAsJsonObject("status").getAsJsonArray("enum").map { it.asString })

        val page = schemas.getAsJsonObject("SearchResponseCustomer").getAsJsonObject("properties")
        assertEquals("#/components/schemas/Customer", page.getAsJsonObject("elements").getAsJsonObject("items")["\$ref"].asString)
    }

    @Test
    fun schemas_withTheSameSimpleName_areQualifiedByTheEnclosingClass() {
        val spec = spec()
        val schemas = spec.getAsJsonObject("components").getAsJsonObject("schemas")
        val create = "OpenApiGeneratorTest.CreateOrder.Response"
        val cancel = "OpenApiGeneratorTest.CancelOrder.Response"
        assertTrue(schemas.getAsJsonObject(create).getAsJsonObject("properties").has("orderId"))
        assertTrue(schemas.getAsJsonObject(cancel).getAsJsonObject("properties").has("cancelled"))
        assertTrue(!schemas.has("Response"))
        // Whoever doesn't clash keeps the simple name.
        assertTrue(schemas.has("Customer"))
        val ref = spec.getAsJsonObject("paths").getAsJsonObject("/orders").getAsJsonObject("post").getAsJsonObject("responses")
            .getAsJsonObject("200").getAsJsonObject("content").getAsJsonObject("application/json").getAsJsonObject("schema")["\$ref"].asString
        assertEquals("#/components/schemas/$create", ref)
    }

    @Test
    fun apiDoc_onTheTypes_documentsSchemasParametersAndSummary() {
        val spec = spec()
        val invoice = spec.getAsJsonObject("components").getAsJsonObject("schemas").getAsJsonObject("OpenApiGeneratorTest.ListInvoices.Response")
        assertEquals("An invoice", invoice["description"].asString)
        val number = invoice.getAsJsonObject("properties").getAsJsonObject("number")
        assertEquals("string", number["type"].asString)
        assertEquals("Invoice number", number["description"].asString)
        assertEquals("2024-0001", number["example"].asString)
        // The example follows the type: a number in an integer field.
        assertTrue(invoice.getAsJsonObject("properties").getAsJsonObject("installments")["example"].asJsonPrimitive.isNumber)
        // Reference to another schema: the description goes next to an allOf (in 3.0, next to $ref it is ignored).
        val customer = invoice.getAsJsonObject("properties").getAsJsonObject("customer")
        assertEquals("Who pays", customer["description"].asString)
        assertEquals("#/components/schemas/Customer", customer.getAsJsonArray("allOf")[0].asJsonObject["\$ref"].asString)

        val op = spec.getAsJsonObject("paths").getAsJsonObject("/customers/{customerId}/invoices").getAsJsonObject("get")
        assertEquals("Lists the invoices", op["summary"].asString)
        assertEquals("Only the session customer's.", op["description"].asString)
        val params = op.getAsJsonArray("parameters").map { it.asJsonObject }
        assertEquals(listOf("customerId", "status", "page"), params.map { it["name"].asString })
        assertEquals("path", params[0]["in"].asString)
        assertEquals("Customer of the invoices", params[0]["description"].asString)
        assertEquals("integer", params[0].getAsJsonObject("schema")["type"].asString)
        assertEquals("Invoice status", params[1]["description"].asString)
        assertEquals("integer", params[2].getAsJsonObject("schema")["type"].asString)
    }

    @Test
    fun security_isEachOperations_andAPublicRouteHasNone() {
        val spec = spec()
        assertFalse(spec.has("security"))
        assertTrue(spec.getAsJsonObject("components").getAsJsonObject("securitySchemes").has("bearerAuth"))
        val paths = spec.getAsJsonObject("paths")
        assertFalse(paths.getAsJsonObject("/catalog/featured").getAsJsonObject("get").has("security"))
        assertEquals(1, paths.getAsJsonObject("/customer/{id}").getAsJsonObject("get").getAsJsonArray("security").size())
    }

    @Test
    fun servedPublicly_atTheConfiguredPath() {
        RestTestServer(api).use { server ->
            val response = server.client().get("/v3/api-docs")
            assertEquals(200, response.status)
            assertEquals(spec(), response.json())
        }
    }

    private fun specOf(api: RestApi): JsonObject = JsonParser.parseString(api.openApiJson).asJsonObject

    @Test
    fun theBasePath_followsEachServer_andAPathOutsideItNamesTheServers() {
        val based = RestApi {
            openApi {
                basePath = "/api"
                servers += "https://shop.example.com/"
            }
            get("/api/items/{id}", public = true, doc = { path("id", Long::class.java) }) { null }
            get("/image/{id}.png", public = true, doc = { path("id", Long::class.java) }) { null }
        }
        val spec = specOf(based)
        assertEquals("https://shop.example.com/api", spec.getAsJsonArray("servers")[0].asJsonObject["url"].asString)
        val paths = spec.getAsJsonObject("paths")
        assertTrue(paths.has("/items/{id}"))
        assertFalse(paths.getAsJsonObject("/items/{id}").has("servers"))
        val outside = paths.getAsJsonObject("/image/{id}.png").getAsJsonArray("servers")
        assertEquals("https://shop.example.com", outside[0].asJsonObject["url"].asString)
    }

    @Test
    fun aPathUnderTheBase_andOneOutsideThatReadAlike_areRefused() {
        val clashing = RestApi {
            openApi { basePath = "/api" }
            get("/api/items", public = true) { null }
            get("/items", public = true) { null }
        }
        val failure = kotlin.runCatching { clashing.openApiJson }.exceptionOrNull()
        assertTrue(failure is IllegalStateException && "/items" in failure.message.orEmpty(), "$failure")
    }
}
