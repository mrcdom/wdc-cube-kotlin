package br.com.wdc.framework.commons.serialization

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** What is not JSON, or not read as the reader is asked to, is refused with the reader's own error. */
class JsonStreamReaderMalformedTest {

    // ── Error cases ──

    @Test
    fun beginObjectOnArrayThrows() {
        val r = JsonStreamReader("[]")
        assertThrows<IllegalStateException> { r.beginObject() }
    }

    @Test
    fun beginArrayOnObjectThrows() {
        val r = JsonStreamReader("{}")
        assertThrows<IllegalStateException> { r.beginArray() }
    }

    @Test
    fun nextBooleanOnStringThrows() {
        val r = JsonStreamReader("\"hello\"")
        assertThrows<IllegalStateException> { r.nextBoolean() }
    }

    @Test
    fun nextNullOnStringThrows() {
        val r = JsonStreamReader("\"hello\"")
        assertThrows<IllegalStateException> { r.nextNull<Any>() }
    }

    @Test
    fun nextIntOnBooleanThrows() {
        val r = JsonStreamReader("true")
        assertThrows<IllegalStateException> { r.nextInt() }
    }

    @Test
    fun nextNameOutsideObjectThrows() {
        val r = JsonStreamReader("[1]")
        r.beginArray()
        assertThrows<IllegalStateException> { r.nextName() }
    }

    @Test
    fun endObjectOnArrayThrows() {
        val r = JsonStreamReader("[1]")
        r.beginArray()
        assertThrows<IllegalStateException> { r.endObject() }
    }

    @Test
    fun endArrayOnObjectThrows() {
        val r = JsonStreamReader("""{"a":1}""")
        r.beginObject()
        assertThrows<IllegalStateException> { r.endArray() }
    }

    @Test
    fun invalidJsonThrows() {
        val r = JsonStreamReader("invalid")
        assertThrows<IllegalStateException> { r.nextString() }
    }

    @Test
    fun unterminatedObjectThrows() {
        val r = JsonStreamReader("""{"a":1""")
        r.beginObject()
        r.nextName()
        r.nextInt()
        assertThrows<IllegalStateException> { r.hasNext() }
    }

    @Test
    fun unterminatedArrayThrows() {
        val r = JsonStreamReader("[1,2")
        r.beginArray()
        r.nextInt()
        r.nextInt()
        assertThrows<IllegalStateException> { r.hasNext() }
    }


    // ── The document ends where its value ends ──

    @Test
    fun contentAfterTheDocument_isRefused() {
        for (json in listOf("""{"a":1}{"a":2}""", "[1][2]", """{"a":1} x""", "012", "1 2", "true false", "null,")) {
            assertThrows<IllegalStateException>(json) { readWhole(json) }
        }
    }

    @Test
    fun whitespaceAfterTheDocument_isFine() {
        val r = JsonStreamReader("{\"a\":1} \n\t ")
        r.beginObject()
        assertEquals("a", r.nextName())
        assertEquals(1, r.nextInt())
        r.endObject()
        assertEquals(SerializationToken.END_DOCUMENT, r.peek())
    }

    @Test
    fun aSkippedDocument_mustEndToo() {
        assertThrows<IllegalStateException> { JsonStreamReader("""{"a":[1,{}]} 1""").skipValue() }
    }

    @Test
    fun contentAfterATopLevelValue_isRefused_whateverReadIt() {
        assertThrows<IllegalStateException> { JsonStreamReader("[1] x").apply { beginArray(); nextInt() }.endArray() }
        assertThrows<IllegalStateException> { JsonStreamReader("false x").nextBoolean() }
        assertThrows<IllegalStateException> { JsonStreamReader("1.5 x").nextDouble() }
        assertThrows<IllegalStateException> { JsonStreamReader("7 x").nextNumber() }
        assertThrows<IllegalStateException> { JsonStreamReader("null x").nextNumber() }
    }


    // ── Malformed text is a syntax error, wherever it stops ──

    @Test
    fun anEmptyArray_mayHoldWhitespace() {
        for (json in listOf("[ ]", "[\n\t]")) {
            val r = JsonStreamReader(json)
            r.beginArray()
            assertFalse(r.hasNext(), json)
            r.endArray()
        }
    }

    @Test
    fun aDocumentCutShort_isASyntaxError() {
        // the reader answers with its own error, never with an index out of the text
        assertThrows<IllegalStateException> { JsonStreamReader("[").apply { beginArray() }.hasNext() }
        for (json in listOf("\"a\\n", "\"a\\", "\"\\u12", "\"abc")) {
            assertThrows<IllegalStateException>(json) { JsonStreamReader(json).nextString() }
        }
        for (json in listOf("1e", "1e+", "1.", "-")) {
            assertThrows<IllegalStateException>(json) { JsonStreamReader(json).nextDouble() }
        }
    }

    @Test
    fun aLiteral_mustBeSpelledWhole() {
        for (json in listOf("tru", "txyz", "fals", "falsy", "nul", "nope", "[tru]", "[nul]")) {
            assertThrows<IllegalStateException>(json) { readWhole(json) }
        }
    }

    private fun readWhole(json: String) {
        val r = JsonStreamReader(json)
        when (r.peek()) {
            SerializationToken.BEGIN_OBJECT, SerializationToken.BEGIN_ARRAY -> r.skipValue()
            SerializationToken.NUMBER -> r.nextInt()
            SerializationToken.BOOLEAN -> r.nextBoolean()
            SerializationToken.NULL -> r.nextNull<Any>()
            else -> r.nextString()
        }
    }
}
