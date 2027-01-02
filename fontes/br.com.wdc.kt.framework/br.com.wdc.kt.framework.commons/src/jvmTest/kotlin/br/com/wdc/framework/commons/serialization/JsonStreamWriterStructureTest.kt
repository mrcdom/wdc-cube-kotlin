package br.com.wdc.framework.commons.serialization

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Writing the structure of a document: objects, arrays, their nesting and their names. */
class JsonStreamWriterStructureTest {

    // ── Empty structures ──

    @Test
    fun emptyObject() {
        val w = JsonStreamWriter()
        w.beginObject().endObject()
        assertEquals("{}", w.result())
    }

    @Test
    fun emptyArray() {
        val w = JsonStreamWriter()
        w.beginArray().endArray()
        assertEquals("[]", w.result())
    }


    // ── Object with properties ──

    @Test
    fun objectWithSingleProperty() {
        val w = JsonStreamWriter()
        w.beginObject()
            .name("key").value("value")
            .endObject()
        assertEquals("""{"key":"value"}""", w.result())
    }

    @Test
    fun objectWithMultipleProperties() {
        val w = JsonStreamWriter()
        w.beginObject()
            .name("a").value(1L)
            .name("b").value("two")
            .name("c").value(true)
            .endObject()
        assertEquals("""{"a":1,"b":"two","c":true}""", w.result())
    }

    @Test
    fun objectWithNullProperties() {
        val w = JsonStreamWriter()
        w.beginObject()
            .name("x").nullValue()
            .name("y").value(null as String?)
            .endObject()
        assertEquals("""{"x":null,"y":null}""", w.result())
    }


    // ── name(id, name) ──

    @Test
    fun nameWithIdAndNonBlankName() {
        val w = JsonStreamWriter()
        w.beginObject()
            .name(1, "field").value(10L)
            .endObject()
        assertEquals("""{"field":10}""", w.result())
    }

    @Test
    fun nameWithIdAndBlankNameUsesId() {
        val w = JsonStreamWriter()
        w.beginObject()
            .name(42, "").value("val")
            .endObject()
        assertEquals("""{"42":"val"}""", w.result())
    }

    @Test
    fun nameWithIdAndWhitespaceOnlyUsesId() {
        val w = JsonStreamWriter()
        w.beginObject()
            .name(7, "   ").value(true)
            .endObject()
        assertEquals("""{"7":true}""", w.result())
    }


    // ── Array with elements ──

    @Test
    fun arrayWithPrimitives() {
        val w = JsonStreamWriter()
        w.beginArray()
            .value(1L)
            .value(2L)
            .value(3L)
            .endArray()
        assertEquals("[1,2,3]", w.result())
    }

    @Test
    fun arrayWithMixedTypes() {
        val w = JsonStreamWriter()
        w.beginArray()
            .value("hello")
            .value(42L)
            .value(true)
            .nullValue()
            .value(3.14)
            .endArray()
        assertEquals("""["hello",42,true,null,3.14]""", w.result())
    }


    // ── Nested structures ──

    @Test
    fun nestedObjectInObject() {
        val w = JsonStreamWriter()
        w.beginObject()
            .name("outer").beginObject()
                .name("inner").value("deep")
            .endObject()
        .endObject()
        assertEquals("""{"outer":{"inner":"deep"}}""", w.result())
    }

    @Test
    fun arrayInObject() {
        val w = JsonStreamWriter()
        w.beginObject()
            .name("items").beginArray()
                .value(1L).value(2L).value(3L)
            .endArray()
        .endObject()
        assertEquals("""{"items":[1,2,3]}""", w.result())
    }

    @Test
    fun objectInArray() {
        val w = JsonStreamWriter()
        w.beginArray()
            .beginObject().name("id").value(1L).endObject()
            .beginObject().name("id").value(2L).endObject()
        .endArray()
        assertEquals("""[{"id":1},{"id":2}]""", w.result())
    }

    @Test
    fun deeplyNested() {
        val w = JsonStreamWriter()
        w.beginObject()
            .name("a").beginObject()
                .name("b").beginArray()
                    .beginObject()
                        .name("c").beginArray()
                            .value(true)
                        .endArray()
                    .endObject()
                .endArray()
            .endObject()
        .endObject()
        assertEquals("""{"a":{"b":[{"c":[true]}]}}""", w.result())
    }

    @Test
    fun nestedEmptyStructures() {
        val w = JsonStreamWriter()
        w.beginObject()
            .name("emptyObj").beginObject().endObject()
            .name("emptyArr").beginArray().endArray()
        .endObject()
        assertEquals("""{"emptyObj":{},"emptyArr":[]}""", w.result())
    }


    // ── Error: value without name in object ──

    @Test
    fun valueWithoutNameInObjectThrows() {
        val w = JsonStreamWriter()
        w.beginObject()
        assertThrows<IllegalStateException> {
            w.value("oops")
        }
    }


    // ── Scope stack growth ──

    @Test
    fun deepNestingExceedsInitialStackSize() {
        val w = JsonStreamWriter()
        val depth = 20 // > initial 16
        repeat(depth) { w.beginArray() }
        w.value(1L)
        repeat(depth) { w.endArray() }
        val result = w.result()
        assertTrue(result.startsWith("[".repeat(depth)))
        assertTrue(result.endsWith("]".repeat(depth)))
        assertTrue(result.contains("1"))
    }


    // ── Complex realistic structure ──

    @Test
    fun realisticJsonDocument() {
        val w = JsonStreamWriter()
        w.beginObject()
            .name("id").value(123L)
            .name("name").value("Test Product")
            .name("price").value(29.99)
            .name("active").value(true)
            .name("description").value(null as String?)
            .name("tags").beginArray()
                .value("electronics")
                .value("sale")
            .endArray()
            .name("metadata").beginObject()
                .name("created").value("2026-01-01")
                .name("views").value(1000L)
            .endObject()
        .endObject()

        val expected = """{"id":123,"name":"Test Product","price":29.99,"active":true,"description":null,"tags":["electronics","sale"],"metadata":{"created":"2026-01-01","views":1000}}"""
        assertEquals(expected, w.result())
    }

    @Test
    fun numbersGivenAsNumber_areSeparatedLikeAnyOtherValue() {
        val w = JsonStreamWriter()
        w.beginObject().name("list").beginArray()
        w.value(1 as Number).value(2.5 as Number).value(null as Number?)
        w.endArray().name("count").value(3L as Number).endObject()
        assertEquals("""{"list":[1,2.5,null],"count":3}""", w.result())
    }
}
