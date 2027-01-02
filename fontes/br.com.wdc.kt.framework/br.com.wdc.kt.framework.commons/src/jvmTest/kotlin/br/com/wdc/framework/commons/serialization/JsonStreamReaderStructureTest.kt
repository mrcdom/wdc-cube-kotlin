package br.com.wdc.framework.commons.serialization

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Reading the structure of a document: objects, arrays, their nesting, and the whitespace between. */
class JsonStreamReaderStructureTest {

    // ── Empty structures ──

    @Test
    fun emptyObject() {
        val r = JsonStreamReader("{}")
        r.beginObject()
        assertFalse(r.hasNext())
        r.endObject()
    }

    @Test
    fun emptyArray() {
        val r = JsonStreamReader("[]")
        r.beginArray()
        assertFalse(r.hasNext())
        r.endArray()
    }


    // ── Object reading ──

    @Test
    fun objectWithSingleProperty() {
        val r = JsonStreamReader("""{"name":"Alice"}""")
        r.beginObject()
        assertTrue(r.hasNext())
        assertEquals("name", r.nextName())
        assertEquals("Alice", r.nextString())
        assertFalse(r.hasNext())
        r.endObject()
    }

    @Test
    fun objectWithMultipleProperties() {
        val r = JsonStreamReader("""{"a":1,"b":"two","c":true}""")
        r.beginObject()

        assertEquals("a", r.nextName())
        assertEquals(1, r.nextInt())

        assertEquals("b", r.nextName())
        assertEquals("two", r.nextString())

        assertEquals("c", r.nextName())
        assertTrue(r.nextBoolean())

        assertFalse(r.hasNext())
        r.endObject()
    }

    @Test
    fun objectWithNullValues() {
        val r = JsonStreamReader("""{"x":null,"y":null}""")
        r.beginObject()

        assertEquals("x", r.nextName())
        assertEquals(SerializationToken.NULL, r.peek())
        assertNull(r.nextNull<Any>())

        assertEquals("y", r.nextName())
        assertNull(r.nextNull<Any>())

        r.endObject()
    }


    // ── Array reading ──

    @Test
    fun arrayWithPrimitives() {
        val r = JsonStreamReader("[1,2,3]")
        r.beginArray()
        val values = mutableListOf<Int>()
        while (r.hasNext()) {
            values.add(r.nextInt())
        }
        r.endArray()
        assertEquals(listOf(1, 2, 3), values)
    }

    @Test
    fun arrayWithMixedTypes() {
        val r = JsonStreamReader("""["hello",42,true,null,3.14]""")
        r.beginArray()

        assertEquals("hello", r.nextString())
        assertEquals(42, r.nextInt())
        assertTrue(r.nextBoolean())
        assertNull(r.nextNull<Any>())
        assertEquals(3.14, r.nextDouble(), 0.001)

        assertFalse(r.hasNext())
        r.endArray()
    }

    @Test
    fun arrayOfStrings() {
        val r = JsonStreamReader("""["a","b","c"]""")
        r.beginArray()
        val values = mutableListOf<String>()
        while (r.hasNext()) {
            values.add(r.nextString())
        }
        r.endArray()
        assertEquals(listOf("a", "b", "c"), values)
    }


    // ── Nested structures ──

    @Test
    fun nestedObjectInObject() {
        val r = JsonStreamReader("""{"outer":{"inner":"deep"}}""")
        r.beginObject()
        assertEquals("outer", r.nextName())
        r.beginObject()
        assertEquals("inner", r.nextName())
        assertEquals("deep", r.nextString())
        r.endObject()
        r.endObject()
    }

    @Test
    fun arrayInObject() {
        val r = JsonStreamReader("""{"items":[1,2,3]}""")
        r.beginObject()
        assertEquals("items", r.nextName())
        r.beginArray()
        assertEquals(1, r.nextInt())
        assertEquals(2, r.nextInt())
        assertEquals(3, r.nextInt())
        r.endArray()
        r.endObject()
    }

    @Test
    fun objectsInArray() {
        val r = JsonStreamReader("""[{"id":1},{"id":2}]""")
        r.beginArray()

        r.beginObject()
        assertEquals("id", r.nextName())
        assertEquals(1, r.nextInt())
        r.endObject()

        r.beginObject()
        assertEquals("id", r.nextName())
        assertEquals(2, r.nextInt())
        r.endObject()

        r.endArray()
    }

    @Test
    fun deeplyNested() {
        val r = JsonStreamReader("""{"a":{"b":[{"c":[true]}]}}""")
        r.beginObject()
        assertEquals("a", r.nextName())
        r.beginObject()
        assertEquals("b", r.nextName())
        r.beginArray()
        r.beginObject()
        assertEquals("c", r.nextName())
        r.beginArray()
        assertTrue(r.nextBoolean())
        r.endArray()
        r.endObject()
        r.endArray()
        r.endObject()
        r.endObject()
    }

    @Test
    fun nestedEmptyStructures() {
        val r = JsonStreamReader("""{"emptyObj":{},"emptyArr":[]}""")
        r.beginObject()

        assertEquals("emptyObj", r.nextName())
        r.beginObject()
        assertFalse(r.hasNext())
        r.endObject()

        assertEquals("emptyArr", r.nextName())
        r.beginArray()
        assertFalse(r.hasNext())
        r.endArray()

        r.endObject()
    }


    // ── Whitespace handling ──

    @Test
    fun objectWithWhitespace() {
        val r = JsonStreamReader("""  {  "key"  :  "value"  }  """)
        r.beginObject()
        assertEquals("key", r.nextName())
        assertEquals("value", r.nextString())
        r.endObject()
    }

    @Test
    fun arrayWithWhitespace() {
        val r = JsonStreamReader("  [  1  ,  2  ,  3  ]  ")
        r.beginArray()
        assertEquals(1, r.nextInt())
        assertEquals(2, r.nextInt())
        assertEquals(3, r.nextInt())
        r.endArray()
    }

    @Test
    fun objectWithNewlinesAndTabs() {
        val json = "{\n\t\"a\": 1,\n\t\"b\": 2\n}"
        val r = JsonStreamReader(json)
        r.beginObject()
        assertEquals("a", r.nextName())
        assertEquals(1, r.nextInt())
        assertEquals("b", r.nextName())
        assertEquals(2, r.nextInt())
        r.endObject()
    }


    // ── Realistic complex document ──

    @Test
    fun realisticJsonDocument() {
        val json = """
        {
            "id": 123,
            "name": "Test Product",
            "price": 29.99,
            "active": true,
            "description": null,
            "tags": ["electronics", "sale"],
            "metadata": {
                "created": "2026-01-01",
                "views": 1000
            }
        }
        """.trimIndent()

        val r = JsonStreamReader(json)
        r.beginObject()

        assertEquals("id", r.nextName())
        assertEquals(123, r.nextInt())

        assertEquals("name", r.nextName())
        assertEquals("Test Product", r.nextString())

        assertEquals("price", r.nextName())
        assertEquals(29.99, r.nextDouble(), 0.001)

        assertEquals("active", r.nextName())
        assertTrue(r.nextBoolean())

        assertEquals("description", r.nextName())
        assertNull(r.nextNull<Any>())

        assertEquals("tags", r.nextName())
        r.beginArray()
        assertEquals("electronics", r.nextString())
        assertEquals("sale", r.nextString())
        r.endArray()

        assertEquals("metadata", r.nextName())
        r.beginObject()
        assertEquals("created", r.nextName())
        assertEquals("2026-01-01", r.nextString())
        assertEquals("views", r.nextName())
        assertEquals(1000, r.nextInt())
        r.endObject()

        r.endObject()
    }
}
