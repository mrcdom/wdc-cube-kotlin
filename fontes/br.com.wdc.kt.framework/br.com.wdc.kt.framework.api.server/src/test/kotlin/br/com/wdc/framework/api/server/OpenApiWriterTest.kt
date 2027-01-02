package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.doc.ApiDoc
import br.com.wdc.framework.api.sample.ORDER_CONTRACTS
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the document says beyond each action's operation: its header, what a customizer adds, and the schemas. */
class OpenApiWriterTest {

    @Suppress("unused")
    enum class Speed { STANDARD, EXPRESS }

    @Suppress("unused")
    class Line(
        @ApiDoc("Unit price", example = "9.90") val price: BigDecimal,
        @ApiDoc("Gift wrapped", example = "true") val gift: Boolean,
        @ApiDoc("Discount", example = "none") val discount: Double?,
        val speed: Speed,
        val labels: Array<String>,
        val stock: Map<String, Int>,
    )

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.obj(key: String) = getValue(key) as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.list(key: String) = getValue(key) as List<Map<String, Any?>>

    @Test
    fun theHeader_goesOutAsGiven_andTheDescribedTagsComeFirst() {
        val writer = OpenApiWriter(ORDER_CONTRACTS).apply {
            title = "Orders"
            version = "2.3.0"
            description = "The orders API"
            server = "/shop/api"
            tag("order", "Orders and their items")
        }
        val tree = writer.document().tree
        val info = tree.obj("info")
        assertEquals("Orders", info["title"])
        assertEquals("2.3.0", info["version"])
        assertEquals("The orders API", info["description"])
        assertEquals(listOf("/shop/api"), tree.list("servers").map { it["url"] })
        val tags = tree.list("tags")
        assertEquals("order", tags.first()["name"])
        assertEquals("Orders and their items", tags.first()["description"])
        assertTrue(tags.drop(1).none { it.containsKey("description") }, "a tag only the actions name says nothing: $tags")

        val plain = OpenApiWriter(ORDER_CONTRACTS).document().tree
        assertEquals("API", plain.obj("info")["title"])
        assertEquals("1.0.0", plain.obj("info")["version"])
        assertFalse(plain.obj("info").containsKey("description"))
        assertEquals(listOf("/api"), plain.list("servers").map { it["url"] })
    }

    @Test
    fun aCustomizer_addsTheRoutesThatAreNoActions_afterTheActions() {
        val writer = OpenApiWriter(ORDER_CONTRACTS).apply {
            customize { document ->
                document.path("/logo.png", mapOf("get" to mapOf("summary" to "The logo")))
                document.schema("Logo", mapOf("type" to "string"))
            }
        }
        val tree = writer.document().tree
        val paths = tree.obj("paths")
        assertEquals("/logo.png", paths.keys.last())
        assertEquals("The logo", paths.obj("/logo.png").obj("get")["summary"])
        assertEquals(mapOf("type" to "string"), tree.obj("components").obj("schemas")["Logo"])
        assertTrue(""""summary": "The logo"""" in writer.toJson())
    }

    @Test
    fun withoutAnActionThatReports_thereAreNoTasks() {
        val paths = OpenApiWriter(ORDER_CONTRACTS).document().tree.obj("paths")
        assertNull(paths["/tasks/{task}"])
    }

    @Test
    fun aSchema_takesTheFieldsExamplesInTheirType_theEnumsNames_arraysAndMaps() {
        val schemas = OpenApiSchemas()
        schemas.schemaOf(Line::class.java)
        @Suppress("UNCHECKED_CAST")
        val line = (schemas.components.getValue("Line") as Map<String, Any?>).obj("properties")
        assertEquals(setOf("price", "gift", "discount", "speed", "labels", "stock"), line.keys)

        val price = line.obj("price")
        assertEquals("Unit price", price["description"])
        assertEquals(BigDecimal("9.90"), price["example"])
        assertEquals(true, line.obj("gift")["example"])
        // an example that is no number stays as written
        val discount = line.obj("discount")
        assertEquals("number", discount["type"])
        assertEquals("none", discount["example"])

        assertEquals(listOf("STANDARD", "EXPRESS"), line.obj("speed")["enum"])
        assertEquals("array", line.obj("labels")["type"])
        assertEquals("string", line.obj("labels").obj("items")["type"])
        assertEquals("object", line.obj("stock")["type"])
    }

    @Test
    fun theJson_isIndented_andLeavesOutWhatIsNull() {
        val json = OpenApiJson.write(linkedMapOf("a" to 1, "b" to null, "c" to listOf("x<y")))
        assertEquals("{\n  \"a\": 1,\n  \"c\": [\n    \"x<y\"\n  ]\n}", json)
    }
}
