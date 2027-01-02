package br.com.wdc.framework.commons.serialization

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** What the writer writes, the reader reads back as it was. */
class JsonRoundTripTest {

    // ── Round-trip: Writer → Reader ──

    @Test
    fun roundTripSimpleObject() {
        val w = JsonStreamWriter()
        w.beginObject()
            .name("id").value(42L)
            .name("name").value("Test")
            .name("active").value(true)
            .name("score").value(9.5)
            .name("data").nullValue()
        .endObject()

        val r = JsonStreamReader(w.result())
        r.beginObject()
        assertEquals("id", r.nextName())
        assertEquals(42L, r.nextLong())
        assertEquals("name", r.nextName())
        assertEquals("Test", r.nextString())
        assertEquals("active", r.nextName())
        assertTrue(r.nextBoolean())
        assertEquals("score", r.nextName())
        assertEquals(9.5, r.nextDouble(), 0.001)
        assertEquals("data", r.nextName())
        assertNull(r.nextNull<Any>())
        r.endObject()
    }

    @Test
    fun roundTripNestedStructure() {
        val w = JsonStreamWriter()
        w.beginObject()
            .name("users").beginArray()
                .beginObject()
                    .name("name").value("Alice")
                    .name("age").value(30L)
                .endObject()
                .beginObject()
                    .name("name").value("Bob")
                    .name("age").value(25L)
                .endObject()
            .endArray()
        .endObject()

        val r = JsonStreamReader(w.result())
        r.beginObject()
        assertEquals("users", r.nextName())
        r.beginArray()

        r.beginObject()
        assertEquals("name", r.nextName())
        assertEquals("Alice", r.nextString())
        assertEquals("age", r.nextName())
        assertEquals(30L, r.nextLong())
        r.endObject()

        r.beginObject()
        assertEquals("name", r.nextName())
        assertEquals("Bob", r.nextString())
        assertEquals("age", r.nextName())
        assertEquals(25L, r.nextLong())
        r.endObject()

        r.endArray()
        r.endObject()
    }

    @Test
    fun roundTripEscapedStrings() {
        val original = "line1\nline2\t\"quoted\"\u0001"
        val w = JsonStreamWriter()
        w.value(original)

        val r = JsonStreamReader(w.result())
        assertEquals(original, r.nextString())
    }
}
