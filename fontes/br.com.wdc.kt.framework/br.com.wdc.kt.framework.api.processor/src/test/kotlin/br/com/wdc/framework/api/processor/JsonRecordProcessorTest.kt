package br.com.wdc.framework.api.processor

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.JsonCodec
import br.com.wdc.framework.commons.serialization.JsonStreamReader
import br.com.wdc.framework.commons.serialization.JsonStreamWriter
import com.tschuchort.compiletesting.JvmCompilationResult
import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import com.tschuchort.compiletesting.configureKsp
import com.tschuchort.compiletesting.sourcesGeneratedBySymbolProcessor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi

/**
 * The processor, run by KSP on a structure compiled in the test: what the generated codec writes and reads, and what
 * the processor refuses, on the declaration that causes it.
 */
@OptIn(ExperimentalCompilerApi::class)
class JsonRecordProcessorTest {

    private fun compile(source: String): JvmCompilationResult = KotlinCompilation().apply {
        sources = listOf(SourceFile.kotlin("Structs.kt", source))
        inheritClassPath = true
        messageOutputStream = System.out
        configureKsp { symbolProcessorProviders += JsonRecordProcessorProvider() }
    }.compile()

    private fun compiled(source: String): JvmCompilationResult {
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        return result
    }

    /** The errors of a compilation that failed, as the processor said them. */
    private fun errors(source: String): List<String> {
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        return result.messages.lines().filter { it.startsWith("e: ") }.map { it.substringAfter(": ").substringAfter(": ") }
            .filter { !it.startsWith("Error occurred in KSP") }
    }

    @Suppress("UNCHECKED_CAST")
    private fun JvmCompilationResult.codec(type: String): JsonCodec<Any> =
        classLoader.loadClass(type).getField("Codec").get(null) as JsonCodec<Any>

    private fun JsonCodec<Any>.read(json: String): Any = read(JsonStreamReader(json))

    private fun JsonCodec<Any>.json(value: Any): String = JsonStreamWriter().also { write(it, value) }.result()

    private fun JsonCodec<Any>.refusal(json: String): String {
        val refused = assertFailsWith<ApiException> { read(json) }
        assertEquals(Api.Error.INVALID_INPUT, refused.error, json)
        return refused.message!!
    }

    private val shop = """
        package sample

        import br.com.wdc.framework.api.JsonCodec
        import br.com.wdc.framework.api.JsonField
        import br.com.wdc.framework.api.JsonRecord

        enum class Size { SMALL, LARGE }

        object Orders {
            @JsonRecord
            data class Part(val code: String, val size: Size) {
                companion object Codec : JsonCodec<Part> by OrdersPartCodec
            }
        }

        @JsonRecord(what = "the order")
        data class Order(
            @JsonField(required = true) val checkoutId: String,
            @JsonField(name = "qty") val quantity: Int,
            @JsonField(required = true) val id: Long,
            val price: Double,
            val gift: Boolean,
            val image: ByteArray,
            val main: Orders.Part,
            val spare: Orders.Part?,
            @JsonField(omitNull = true) val note: String?,
            val label: String?,
            val parts: List<Orders.Part>,
            val tags: List<String>?,
            @JsonField(required = true) val sizes: List<Size>,
            val `in`: Long? = null,
        ) {
            companion object Codec : JsonCodec<Order> by OrderCodec
        }
    """.trimIndent()

    private val order = """{"checkoutId":"c-1","qty":2,"id":7,"price":1.5,"gift":true,"image":"AQI=",""" +
        """"main":{"code":"m","size":"SMALL"},"spare":null,"label":null,"parts":[{"code":"p","size":"LARGE"}],""" +
        """"tags":null,"sizes":["LARGE"],"in":null}"""

    @Test
    fun theCodecWritesEachParameterInItsOrder_underItsJsonName_andReadsItBack() {
        val codec = compiled(shop).codec("sample.Order")
        assertEquals(order, codec.json(codec.read(order)))
        assertEquals(
            """{"checkoutId":"c-1","qty":2,"id":7,"price":1.5,"gift":true,"image":"AQI=",""" +
                """"main":{"code":"m","size":"SMALL"},"spare":{"code":"s","size":"LARGE"},"note":"n","label":"l",""" +
                """"parts":[],"tags":["a"],"sizes":[],"in":3}""",
            codec.json(
                codec.read(
                    """{"in":3,"sizes":[],"tags":["a"],"label":"l","note":"n","spare":{"code":"s","size":"LARGE"},""" +
                        """"main":{"code":"m","size":"SMALL"},"image":"AQI=","gift":true,"price":1.5,"id":7,"qty":2,""" +
                        """"checkoutId":"c-1","unknown":{"skipped":[1]}}""",
                ),
            ),
        )
    }

    @Test
    fun aListMissingReadsEmpty_unlessItIsNullable_orRequired() {
        val codec = compiled(shop).codec("sample.Order")
        val without = order.replace(""""parts":[{"code":"p","size":"LARGE"}],""", "").replace(""""tags":null,""", "")
        assertEquals(order.replace("""[{"code":"p","size":"LARGE"}]""", "[]"), codec.json(codec.read(without)))
        assertEquals(
            "The field 'sizes' of the order is required",
            codec.refusal(order.replace(""""sizes":["LARGE"],""", "")),
        )
        assertEquals(
            "The field 'parts' of the order is required",
            codec.refusal(order.replace("""[{"code":"p","size":"LARGE"}]""", "[null]")),
        )
    }

    @Test
    fun whatIsRequired_isRefused_withTheStructuresWhat() {
        val codec = compiled(shop).codec("sample.Order")
        assertEquals("The field 'checkoutId' of the order is required", codec.refusal(order.replace("\"c-1\"", "\" \"")))
        assertEquals("The field 'id' of the order is required", codec.refusal(order.replace(""""id":7,""", "")))
        assertEquals("The field 'gift' of the order is required", codec.refusal(order.replace("true", "null")))
        assertEquals("The field 'main' of the order is required", codec.refusal(order.replace(""""main":{"code":"m","size":"SMALL"},""", """"main":null,""")))
        assertEquals("The field 'qty' of the order must be a whole number", codec.refusal(order.replace(":2,", ":2.5,")))
        assertEquals("The field 'label' of the order must be a text", codec.refusal(order.replace(""""label":null""", """"label":1""")))
        assertEquals(
            "The field 'code' of the part must be a text",
            compiled(shop).codec("sample.Orders\$Part").refusal("""{"size":"SMALL"}"""),
        )
    }

    @Test
    fun aRequiredTextIsCheckedWhenWritten_too() {
        val result = compiled(
            """
            package sample

            import br.com.wdc.framework.api.JsonCodec
            import br.com.wdc.framework.api.JsonField
            import br.com.wdc.framework.api.JsonRecord

            @JsonRecord
            data class SignInName(@JsonField(required = true) val userName: String) {
                companion object Codec : JsonCodec<SignInName> by SignInNameCodec
            }
            """.trimIndent(),
        )
        val type = result.classLoader.loadClass("sample.SignInName")
        val blank = type.getConstructor(String::class.java).newInstance(" ")
        val refused = assertFailsWith<ApiException> { result.codec("sample.SignInName").json(blank) }
        assertEquals("The field 'userName' of the sign in name is required", refused.message)
        assertTrue(result.sourcesGeneratedBySymbolProcessor.any { it.name == "SignInNameCodec.kt" })
    }

    @Test
    fun aStructureWithoutItsCodecCompanion_isRefused_withTheDeclarationToWrite() {
        assertEquals(
            listOf("A @JsonRecord hands out its codec: declare companion object Codec : JsonCodec<Item> by ItemCodec"),
            errors(
                """
                package sample

                import br.com.wdc.framework.api.JsonRecord

                @JsonRecord
                data class Item(val id: Long)
                """.trimIndent(),
            ).filter { "@JsonRecord" in it },
        )
    }

    @Test
    fun aParameterOfATypeWithNoCodec_isRefusedOnIt() {
        val errors = errors(
            """
            package sample

            import br.com.wdc.framework.api.JsonCodec
            import br.com.wdc.framework.api.JsonRecord

            @JsonRecord
            data class Item(val id: Long, val tags: Map<String, String>) {
                companion object Codec : JsonCodec<Item> by ItemCodec
            }
            """.trimIndent(),
        )
        assertTrue(errors.any { it.startsWith("No codec for kotlin.collections.Map: a parameter of a @JsonRecord is a String") }, errors.toString())
    }

    @Test
    fun theRulesThatContradictTheType_areRefused() {
        fun refusalOf(parameter: String) = errors(
            """
            package sample

            import br.com.wdc.framework.api.JsonCodec
            import br.com.wdc.framework.api.JsonField
            import br.com.wdc.framework.api.JsonRecord

            @JsonRecord
            class Item($parameter) {
                companion object Codec : JsonCodec<Item> by ItemCodec
            }
            """.trimIndent(),
        ).filter { "Item" !in it }

        assertEquals(
            listOf("A nullable parameter is not required: `null` is one of its values"),
            refusalOf("@JsonField(required = true) val name: String?"),
        )
        assertEquals(
            listOf("Only a nullable parameter leaves its `null` out: 'name' is never `null`"),
            refusalOf("@JsonField(omitNull = true) val name: String"),
        )
        assertEquals(
            listOf("A structure is not required: one that is not nullable is already refused when it is missing"),
            refusalOf("@JsonField(required = true) val next: Item"),
        )
        assertEquals(
            listOf("A list of a @JsonRecord never holds `null`: its item type is not nullable"),
            refusalOf("val tags: List<String?>"),
        )
        assertEquals(
            listOf("A parameter of a @JsonRecord is a val: its codec reads it back to write it"),
            refusalOf("id: Long"),
        )
        assertEquals(
            listOf("A parameter of a @JsonRecord is a val, not a var: a structure does not change once read"),
            refusalOf("var id: Long"),
        )
        assertEquals(
            listOf("Two parameters of a @JsonRecord go under the JSON name 'id'"),
            refusalOf("val id: Long, @JsonField(name = \"id\") val key: Long"),
        )
    }

    @Test
    fun onlyAClassThatIsNotPrivateNorGeneric_isARecord() {
        val errors = errors(
            """
            package sample

            import br.com.wdc.framework.api.JsonCodec
            import br.com.wdc.framework.api.JsonRecord

            @JsonRecord
            interface Shape

            object Holder {
                @JsonRecord
                private class Hidden(val id: Long) {
                    companion object Codec : JsonCodec<Hidden> by HolderHiddenCodec
                }
            }

            @JsonRecord
            class Box<T>(val content: T)
            """.trimIndent(),
        )
        assertTrue("@JsonRecord marks a class" in errors, errors.toString())
        assertTrue("A @JsonRecord is not private: its codec, an object of its package, reads it" in errors, errors.toString())
        assertTrue("A @JsonRecord has no type parameters: its codec writes one type" in errors, errors.toString())
    }

    @Test
    fun anEnumsNameItDoesNotKnow_readsAsNullInANullableField_andIsRefusedInAnyOther() {
        val codec = compiled(
            """
            package sample
            import br.com.wdc.framework.api.JsonCodec
            import br.com.wdc.framework.api.JsonRecord
            enum class Size { SMALL, LARGE }
            @JsonRecord
            class Box(val size: Size, val lid: Size?) { companion object Codec : JsonCodec<Box> by BoxCodec }
            """.trimIndent(),
        ).codec("sample.Box")
        assertEquals("""{"size":"SMALL","lid":null}""", codec.json(codec.read("""{"size":"SMALL","lid":"HUGE"}""")))
        assertEquals("""{"size":"SMALL","lid":"LARGE"}""", codec.json(codec.read("""{"size":"SMALL","lid":"LARGE"}""")))
        assertFailsWith<IllegalArgumentException> { codec.read("""{"size":"HUGE","lid":null}""") }
    }

    @Test
    fun onlyANullableList_isMarkedNullable() {
        fun record(parameter: String) = """
            package sample
            import br.com.wdc.framework.api.JsonCodec
            import br.com.wdc.framework.api.JsonField
            import br.com.wdc.framework.api.JsonRecord
            @JsonRecord
            class Box($parameter) { companion object Codec : JsonCodec<Box> by BoxCodec }
        """.trimIndent()
        val codec = compiled(record("@JsonField(nullable = true) val tags: List<String>?")).codec("sample.Box")
        assertEquals("""{"tags":null}""", codec.json(codec.read("{}")))
        assertEquals("""{"tags":[]}""", codec.json(codec.read("""{"tags":[]}""")))
        for (other in listOf("val tags: List<String>", "val tags: String?")) {
            assertEquals(
                "Only a nullable list tells its `null` from an empty one: 'tags' is no `List<…>?`",
                errors(record("@JsonField(nullable = true) $other")).first(),
            )
        }
    }
}
