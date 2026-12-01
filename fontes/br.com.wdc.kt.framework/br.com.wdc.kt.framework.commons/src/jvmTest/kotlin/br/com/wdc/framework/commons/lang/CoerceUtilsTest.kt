package br.com.wdc.framework.commons.lang

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** The coercions the form parameters of an action and the JSON readers go through. */
class CoerceUtilsTest {

    @Test
    fun aNumber_comesFromANumberOrItsText_andEmptyTextIsNoValue() {
        assertEquals(7L, CoerceUtils.asLong(7))
        assertEquals(42L, CoerceUtils.asLong("42"))
        assertEquals(-3L, CoerceUtils.asLong(-3L))
        assertEquals(1L, CoerceUtils.asLong(true))
        assertEquals(0L, CoerceUtils.asLong(false))
        assertEquals(7, CoerceUtils.asInteger(7L))
        assertEquals(12, CoerceUtils.asInteger("12"))
        assertEquals(1, CoerceUtils.asInteger(true))
        assertEquals(1.5, CoerceUtils.asDouble("1.5"))
        assertEquals(2.0, CoerceUtils.asDouble(2))
        assertEquals("42", CoerceUtils.asString(42))
        assertEquals("text", CoerceUtils.asString("text"))

        // nothing sent: null, or the default the caller gave
        assertNull(CoerceUtils.asLong(null))
        assertNull(CoerceUtils.asLong(""))
        assertNull(CoerceUtils.asInteger(""))
        assertNull(CoerceUtils.asDouble(""))
        assertNull(CoerceUtils.asString(null))
        assertEquals(5L, CoerceUtils.asLong("", 5L))
        assertEquals(5, CoerceUtils.asInteger(null, 5))
        assertEquals("none", CoerceUtils.asString(null, "none"))

        // what is no number is refused, not read as zero
        assertFailsWith<NumberFormatException> { CoerceUtils.asLong("x") }
        assertFailsWith<NumberFormatException> { CoerceUtils.asInteger("1.5") }
        assertFailsWith<NumberFormatException> { CoerceUtils.asDouble("one") }
        assertFailsWith<NumberFormatException> { CoerceUtils.asLong(listOf(1)) }
        assertFailsWith<NumberFormatException> { CoerceUtils.asInteger(mapOf("a" to 1)) }
    }

    @Test
    fun aBoolean_comesFromItsWords_lettersAndNumbers() {
        for (yes in listOf<Any>(true, "true", "TRUE", "sim", "Sim", "t", "T", "s", "S", 'T', 's', 1, 2L)) {
            assertEquals(true, CoerceUtils.asBoolean(yes), "$yes")
        }
        for (no in listOf<Any>(false, "false", "False", "nao", "NAO", "f", "F", "n", "N", 'f', 'N', 0, 0L)) {
            assertEquals(false, CoerceUtils.asBoolean(no), "$no")
        }
        assertNull(CoerceUtils.asBoolean(null))
        assertNull(CoerceUtils.asBoolean(""))
        assertEquals(true, CoerceUtils.asBoolean("", true))
        assertEquals(false, CoerceUtils.asBoolean(null, false))

        assertFailsWith<IllegalArgumentException> { CoerceUtils.asBoolean("maybe") }
        assertFailsWith<IllegalArgumentException> { CoerceUtils.asBoolean(listOf(true)) }
    }

    @Test
    fun aNumberThatDoesNotFit_orHasAFraction_isRefused_notCutToFit() {
        // cut to fit, 4294967297 was the Int 1 and 2.9 the 2
        assertFailsWith<NumberFormatException> { CoerceUtils.asInteger(4294967297L) }
        assertFailsWith<NumberFormatException> { CoerceUtils.asInteger(2.9) }
        assertFailsWith<NumberFormatException> { CoerceUtils.asInteger(Double.NaN) }
        assertFailsWith<NumberFormatException> { CoerceUtils.asLong(1e30) }
        assertFailsWith<NumberFormatException> { CoerceUtils.asLong(9.223372036854775808E18) }
        assertFailsWith<NumberFormatException> { CoerceUtils.asLong(0.5f) }
        assertFailsWith<NumberFormatException> { CoerceUtils.asShort(40000) }
        assertFailsWith<NumberFormatException> { CoerceUtils.asByte(-129L) }

        // what fits is taken, whatever kind of number carries it
        assertEquals(Int.MAX_VALUE, CoerceUtils.asInteger(Int.MAX_VALUE.toLong()))
        assertEquals(Int.MIN_VALUE, CoerceUtils.asInteger(Int.MIN_VALUE.toDouble()))
        assertEquals(7, CoerceUtils.asInteger(7.0))
        assertEquals(-9223372036854775807L - 1, CoerceUtils.asLong(-9.223372036854775808E18))
        assertEquals(12L, CoerceUtils.asLong(java.math.BigInteger.valueOf(12)))
        assertEquals(127.toByte(), CoerceUtils.asByte(127))
    }
}
