package br.com.wdc.framework.commons.serialization

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Moving through a document: what comes next, whether there is more, and skipping a value whole. */
class JsonStreamReaderNavigationTest {

    // ── Peek tokens ──

    @Test
    fun peekBeginObject() {
        val r = JsonStreamReader("{}")
        assertEquals(SerializationToken.BEGIN_OBJECT, r.peek())
    }

    @Test
    fun peekBeginArray() {
        val r = JsonStreamReader("[]")
        assertEquals(SerializationToken.BEGIN_ARRAY, r.peek())
    }

    @Test
    fun peekStringToken() {
        val r = JsonStreamReader("\"hello\"")
        assertEquals(SerializationToken.STRING, r.peek())
    }

    @Test
    fun peekNumberToken() {
        val r = JsonStreamReader("42")
        assertEquals(SerializationToken.NUMBER, r.peek())
    }

    @Test
    fun peekBooleanToken() {
        val r = JsonStreamReader("true")
        assertEquals(SerializationToken.BOOLEAN, r.peek())
    }

    @Test
    fun peekNullToken() {
        val r = JsonStreamReader("null")
        assertEquals(SerializationToken.NULL, r.peek())
    }

    @Test
    fun peekNameInObject() {
        val r = JsonStreamReader("""{"a":1}""")
        r.beginObject()
        assertEquals(SerializationToken.NAME, r.peek())
    }

    @Test
    fun peekEndObjectAfterAllNames() {
        val r = JsonStreamReader("""{"a":1}""")
        r.beginObject()
        r.nextName()
        r.nextInt()
        assertEquals(SerializationToken.END_OBJECT, r.peek())
    }

    @Test
    fun peekEndArrayAfterAllElements() {
        val r = JsonStreamReader("[1]")
        r.beginArray()
        r.nextInt()
        assertEquals(SerializationToken.END_ARRAY, r.peek())
    }


    // ── skipValue ──

    @Test
    fun skipString() {
        val r = JsonStreamReader("""{"skip":"ignored","keep":"found"}""")
        r.beginObject()
        assertEquals("skip", r.nextName())
        r.skipValue()
        assertEquals("keep", r.nextName())
        assertEquals("found", r.nextString())
        r.endObject()
    }

    @Test
    fun skipNumber() {
        val r = JsonStreamReader("""{"skip":42,"keep":"yes"}""")
        r.beginObject()
        assertEquals("skip", r.nextName())
        r.skipValue()
        assertEquals("keep", r.nextName())
        assertEquals("yes", r.nextString())
        r.endObject()
    }

    @Test
    fun skipBoolean() {
        val r = JsonStreamReader("""{"skip":true,"keep":1}""")
        r.beginObject()
        assertEquals("skip", r.nextName())
        r.skipValue()
        assertEquals("keep", r.nextName())
        assertEquals(1, r.nextInt())
        r.endObject()
    }

    @Test
    fun skipNull() {
        val r = JsonStreamReader("""{"skip":null,"keep":"ok"}""")
        r.beginObject()
        assertEquals("skip", r.nextName())
        r.skipValue()
        assertEquals("keep", r.nextName())
        assertEquals("ok", r.nextString())
        r.endObject()
    }

    @Test
    fun skipNestedObject() {
        val r = JsonStreamReader("""{"skip":{"a":1,"b":{"c":2}},"keep":"yes"}""")
        r.beginObject()
        assertEquals("skip", r.nextName())
        r.skipValue()
        assertEquals("keep", r.nextName())
        assertEquals("yes", r.nextString())
        r.endObject()
    }

    @Test
    fun skipNestedArray() {
        val r = JsonStreamReader("""{"skip":[1,[2,3],4],"keep":"yes"}""")
        r.beginObject()
        assertEquals("skip", r.nextName())
        r.skipValue()
        assertEquals("keep", r.nextName())
        assertEquals("yes", r.nextString())
        r.endObject()
    }

    @Test
    fun skipComplexNestedStructure() {
        val r = JsonStreamReader("""{"skip":{"arr":[{"nested":true},null,[]],"val":"x"},"keep":42}""")
        r.beginObject()
        assertEquals("skip", r.nextName())
        r.skipValue()
        assertEquals("keep", r.nextName())
        assertEquals(42, r.nextInt())
        r.endObject()
    }

    @Test
    fun skipNameInObject() {
        val r = JsonStreamReader("""{"a":1,"b":2}""")
        r.beginObject()
        r.skipValue() // skips name "a"
        // After skipping a name, we should be at the value
        r.skipValue() // skips value 1
        assertEquals("b", r.nextName())
        assertEquals(2, r.nextInt())
        r.endObject()
    }


    // ── hasNext on various positions ──

    @Test
    fun hasNextReturnsFalseOnEmptyObject() {
        val r = JsonStreamReader("{}")
        r.beginObject()
        assertFalse(r.hasNext())
    }

    @Test
    fun hasNextReturnsTrueOnNonEmptyObject() {
        val r = JsonStreamReader("""{"a":1}""")
        r.beginObject()
        assertTrue(r.hasNext())
    }

    @Test
    fun hasNextReturnsFalseAfterLastProperty() {
        val r = JsonStreamReader("""{"a":1}""")
        r.beginObject()
        r.nextName()
        r.nextInt()
        assertFalse(r.hasNext())
    }

    @Test
    fun hasNextReturnsFalseOnEmptyArray() {
        val r = JsonStreamReader("[]")
        r.beginArray()
        assertFalse(r.hasNext())
    }

    @Test
    fun hasNextReturnsTrueOnNonEmptyArray() {
        val r = JsonStreamReader("[1]")
        r.beginArray()
        assertTrue(r.hasNext())
    }

    @Test
    fun hasNextReturnsFalseAfterLastElement() {
        val r = JsonStreamReader("[1]")
        r.beginArray()
        r.nextInt()
        assertFalse(r.hasNext())
    }
}
