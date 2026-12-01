package br.com.wdc.framework.rest.json

import com.google.gson.JsonParseException
import com.google.gson.TypeAdapter
import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Reading Kotlin classes through the primary constructor. The `testFinalFields` task runs this class on JDK 26 with
 * reflective writing of final fields blocked: if reading goes back to writing `val` by reflection, it fails.
 */
class KotlinConstructorFactoryTest {

    data class Order(val id: Long, val customer: String, val note: String?)

    data class WithDefaults(val id: Long = 0, val status: String = "open", val tags: List<String> = emptyList(), val note: String? = "none")

    data class Named(@SerializedName("customer_name", alternate = ["customerName", "name"]) val customer: String)

    data class Page<T>(val count: Int, val elements: List<T>)

    data class Validated(val quantity: Int) {
        init {
            require(quantity > 0) { "quantity must be positive" }
        }
    }

    class WithBody(val id: Long) {
        var label: String? = null
        val fixed: String = "fixed"
    }

    data class Nested(val order: Order, val due: LocalDate?)

    data class WithTransient(val id: Long, @Transient val tenant: String = "default", @Transient val trace: String? = null)

    class TransientRequired(val id: Long, @Transient val tenant: String)

    /** Reads only text: handed a null, it fails. */
    class Shout : TypeAdapter<String>() {
        override fun write(out: JsonWriter, value: String?) {
            out.value(value?.uppercase())
        }

        override fun read(input: JsonReader): String = input.nextString().uppercase()
    }

    /** Handles the null itself. */
    class OrBlank : TypeAdapter<String>() {
        override fun write(out: JsonWriter, value: String?) {
            out.value(value)
        }

        override fun read(input: JsonReader): String {
            if (input.peek() == JsonToken.NULL) {
                input.nextNull()
                return ""
            }
            return input.nextString()
        }
    }

    data class Adapted(
        @JsonAdapter(Shout::class) val code: String?,
        @JsonAdapter(OrBlank::class, nullSafe = false) val label: String?,
    )

    private val mapper = GsonJsonMapper(JsonOptions.springDefaults())

    @Test
    fun aMissingField_andANullOne_areToldApart_byTheirJsonName() {
        val missing = assertFailsWith<JsonParseException> { mapper.fromJson<Order>("""{"id":7}""") }
        assertEquals("Missing required field 'customer'", missing.message)
        val nulled = assertFailsWith<JsonParseException> { mapper.fromJson<Order>("""{"id":7,"customer":null}""") }
        assertEquals("Field 'customer' must not be null", nulled.message)

        assertEquals("Missing required field 'customer_name'", assertFailsWith<JsonParseException> { mapper.fromJson<Named>("{}") }.message)
        assertEquals(
            "Field 'customer_name' must not be null",
            assertFailsWith<JsonParseException> { mapper.fromJson<Named>("""{"customerName":null}""") }.message,
        )
    }

    @Test
    fun nullElements_amongObjects_areRead() {
        val read = mapper.fromJson<List<Order?>>("""[null,{"id":1,"customer":"Ana"},null,{"id":2,"customer":"Bia"}]""")
        assertEquals(listOf(null, Order(1, "Ana", null), null, Order(2, "Bia", null)), read)
    }

    @Test
    fun fieldAdapter_seesANull_onlyIfItIsNotNullSafe() {
        assertEquals(Adapted("AB", "x"), mapper.fromJson<Adapted>("""{"code":"ab","label":"x"}"""))
        // null safe (the default): the null never reaches the adapter; otherwise the adapter answers for it
        assertEquals(Adapted(null, ""), mapper.fromJson<Adapted>("""{"code":null,"label":null}"""))
    }

    @Test
    fun transientParameters_areNotReadFromJson() {
        val read = mapper.fromJson<WithTransient>("""{"id":1,"tenant":"forged","trace":"forged"}""")
        assertEquals("default", read.tenant)
        assertNull(read.trace)
        assertEquals(1L, read.id)
        // writing still omits the transients
        assertEquals("""{"id":1}""", mapper.toJson(WithTransient(1, "x", "y")))
    }

    @Test
    fun transientParameter_withoutDefaultOrNull_isADeclarationError() {
        // writing doesn't depend on the reader
        assertEquals("""{"id":1}""", mapper.toJson(TransientRequired(1, "x")))
        val error = assertFailsWith<JsonDeclarationException> { mapper.fromJson<TransientRequired>("""{"id":1}""") }
        assertTrue(TransientRequired::class.java.name in error.message!!, error.message)
        assertTrue("'tenant'" in error.message!!, error.message)
    }

    @Test
    fun readsValClasses_throughTheConstructor() {
        assertEquals(Order(7, "Ana", null), mapper.fromJson<Order>("""{"id":7,"customer":"Ana"}"""))
        assertEquals(Order(7, "Ana", "x"), mapper.fromJson<Order>("""{"id":7,"customer":"Ana","note":"x","unknown":1}"""))
    }

    @Test
    fun defaults_applyToAbsentFields_andToExplicitNullInNonNullableOnes() {
        assertEquals(WithDefaults(), mapper.fromJson<WithDefaults>("{}"))
        assertEquals(WithDefaults(id = 3, status = "open"), mapper.fromJson<WithDefaults>("""{"id":3,"status":null}"""))
        // on a nullable, the explicit null wins over the default
        assertNull(mapper.fromJson<WithDefaults>("""{"note":null}""").note)
        assertEquals(listOf("a"), mapper.fromJson<WithDefaults>("""{"tags":["a"]}""").tags)
    }

    @Test
    fun requiredFields_missingOrNull_areRefused() {
        val missing = assertFailsWith<JsonParseException> { mapper.fromJson<Order>("""{"id":7}""") }
        assertTrue("customer" in missing.message!!)
        val nulled = assertFailsWith<JsonParseException> { mapper.fromJson<Order>("""{"id":7,"customer":null}""") }
        assertTrue("customer" in nulled.message!!)
    }

    @Test
    fun serializedName_andItsAlternates() {
        assertEquals("Ana", mapper.fromJson<Named>("""{"customer_name":"Ana"}""").customer)
        assertEquals("Bia", mapper.fromJson<Named>("""{"customerName":"Bia"}""").customer)
        assertEquals("Caio", mapper.fromJson<Named>("""{"name":"Caio"}""").customer)
        assertEquals("""{"customer_name":"Ana"}""", mapper.toJson(Named("Ana")))
    }

    @Test
    fun genericClasses_resolveTheirTypeArguments() {
        val page = mapper.fromJson<Page<Order>>("""{"count":1,"elements":[{"id":1,"customer":"Ana"}]}""")
        assertEquals(Order(1, "Ana", null), page.elements.single())
        assertEquals(listOf(Order(1, "Ana", null)), mapper.fromJson<List<Order>>("""[{"id":1,"customer":"Ana"}]"""))
    }

    @Test
    fun validationInInit_surfacesAsItsOwnException() {
        val e = assertFailsWith<IllegalArgumentException> { mapper.fromJson<Validated>("""{"quantity":0}""") }
        assertEquals("quantity must be positive", e.message)
    }

    @Test
    fun bodyVar_isWrittenAfterConstruction_bodyVal_isLeftAlone() {
        val value = mapper.fromJson<WithBody>("""{"id":1,"label":"x","fixed":"other"}""")
        assertEquals("x", value.label)
        assertEquals("fixed", value.fixed)
    }

    @Test
    fun nestedObjects_andDates_andNullRoot() {
        val value = mapper.fromJson<Nested>("""{"order":{"id":2,"customer":"Ana"},"due":"2026-11-03"}""")
        assertEquals(Order(2, "Ana", null), value.order)
        assertEquals(LocalDate.of(2026, 11, 3), value.due)
        assertNull(mapper.fromJson<Nested?>("null"))
        assertFailsWith<JsonParseException> { mapper.fromJson<Nested>("""{"order":[1]}""") }
    }

    @Test
    fun writing_isUnchanged() {
        assertEquals("""{"id":7,"customer":"Ana","note":null}""", mapper.toJson(Order(7, "Ana", null)))
        assertEquals("""{"id":7,"customer":"Ana"}""", GsonJsonMapper().toJson(Order(7, "Ana", null)))
    }
}
