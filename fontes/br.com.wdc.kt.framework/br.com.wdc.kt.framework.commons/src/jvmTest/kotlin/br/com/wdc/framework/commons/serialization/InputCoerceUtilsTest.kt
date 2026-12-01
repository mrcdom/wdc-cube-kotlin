package br.com.wdc.framework.commons.serialization

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** Reading a typed value from whatever JSON token carries it: the entity and criteria codecs read every field so. */
class InputCoerceUtilsTest {

    private fun json(text: String) = JsonStreamReader(text)

    @Test
    fun aValue_isReadFromTheTokenThatCarriesIt() {
        assertEquals(42L, InputCoerceUtils.asLong(json("42")))
        assertEquals(42L, InputCoerceUtils.asLong(json("\"42\"")))
        assertEquals(1L, InputCoerceUtils.asLong(json("true")))
        assertEquals(7, InputCoerceUtils.asInteger(json("7")))
        assertEquals(7, InputCoerceUtils.asInteger(json("\"7\"")))
        assertEquals(0, InputCoerceUtils.asInteger(json("false")))
        assertEquals(1.5, InputCoerceUtils.asDouble(json("1.5")))
        assertEquals(1.5, InputCoerceUtils.asDouble(json("\"1.5\"")))
        assertEquals(1.0, InputCoerceUtils.asDouble(json("true")))

        assertEquals("text", InputCoerceUtils.asString(json("\"text\"")))
        assertEquals("42", InputCoerceUtils.asString(json("42")))
        assertEquals("1.5", InputCoerceUtils.asString(json("1.5")))
        assertEquals("true", InputCoerceUtils.asString(json("true")))

        assertEquals(true, InputCoerceUtils.asBoolean(json("true")))
        assertEquals(false, InputCoerceUtils.asBoolean(json("false")))
        assertEquals(true, InputCoerceUtils.asBoolean(json("\"sim\"")))
        assertEquals(false, InputCoerceUtils.asBoolean(json("\"false\"")))
        assertEquals(true, InputCoerceUtils.asBoolean(json("1")))
        assertEquals(false, InputCoerceUtils.asBoolean(json("0")))
    }

    @Test
    fun aNull_isTheDefault_andIsConsumed() {
        assertNull(InputCoerceUtils.asLong(json("null")))
        assertNull(InputCoerceUtils.asInteger(json("null")))
        assertNull(InputCoerceUtils.asDouble(json("null")))
        assertNull(InputCoerceUtils.asString(json("null")))
        assertNull(InputCoerceUtils.asBoolean(json("null")))
        assertEquals(9L, InputCoerceUtils.asLong(json("null"), 9L))
        assertEquals("none", InputCoerceUtils.asString(json("null"), "none"))
        assertEquals(true, InputCoerceUtils.asBoolean(json("null"), true))

        // the null is read, not only looked at: the next value is the next element
        val input = json("[null,5,null,\"x\"]")
        input.beginArray()
        assertNull(InputCoerceUtils.asLong(input))
        assertEquals(5L, InputCoerceUtils.asLong(input))
        assertNull(InputCoerceUtils.asString(input))
        assertEquals("x", InputCoerceUtils.asString(input))
        input.endArray()
    }

    @Test
    fun aTokenThatCarriesNoSuchValue_isRefused() {
        assertFailsWith<IllegalStateException> { InputCoerceUtils.asLong(json("{}")) }
        assertFailsWith<IllegalStateException> { InputCoerceUtils.asInteger(json("[1]")) }
        assertFailsWith<IllegalStateException> { InputCoerceUtils.asDouble(json("{}")) }
        assertFailsWith<IllegalStateException> { InputCoerceUtils.asString(json("[\"a\"]")) }
        assertFailsWith<IllegalStateException> { InputCoerceUtils.asBoolean(json("{}")) }

        assertFailsWith<NumberFormatException> { InputCoerceUtils.asLong(json("\"abc\"")) }
        assertFailsWith<NumberFormatException> { InputCoerceUtils.asLong(json("1.5")) }
        assertFailsWith<NumberFormatException> { InputCoerceUtils.asInteger(json("9999999999")) }
        assertFailsWith<IllegalArgumentException> { InputCoerceUtils.asBoolean(json("\"maybe\"")) }
    }
}
