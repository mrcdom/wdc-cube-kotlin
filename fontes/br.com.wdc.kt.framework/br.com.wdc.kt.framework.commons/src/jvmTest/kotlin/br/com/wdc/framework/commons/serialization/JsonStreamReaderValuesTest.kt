package br.com.wdc.framework.commons.serialization

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Reading the values of a document: numbers, booleans and null, and each read as another type asks for it. */
class JsonStreamReaderValuesTest {

    // ── Primitive values at root ──

    @Test
    fun stringAtRoot() {
        val r = JsonStreamReader("\"hello world\"")
        assertEquals("hello world", r.nextString())
    }

    @Test
    fun integerAtRoot() {
        val r = JsonStreamReader("42")
        assertEquals(42, r.nextInt())
    }

    @Test
    fun longAtRoot() {
        val r = JsonStreamReader("9223372036854775807")
        assertEquals(Long.MAX_VALUE, r.nextLong())
    }

    @Test
    fun doubleAtRoot() {
        val r = JsonStreamReader("3.14")
        assertEquals(3.14, r.nextDouble(), 0.001)
    }

    @Test
    fun booleanTrueAtRoot() {
        val r = JsonStreamReader("true")
        assertTrue(r.nextBoolean())
    }

    @Test
    fun booleanFalseAtRoot() {
        val r = JsonStreamReader("false")
        assertFalse(r.nextBoolean())
    }

    @Test
    fun nullAtRoot() {
        val r = JsonStreamReader("null")
        assertNull(r.nextNull<Any>())
    }

    @Test
    fun negativeIntAtRoot() {
        val r = JsonStreamReader("-10")
        assertEquals(-10, r.nextInt())
    }

    @Test
    fun negativeDoubleAtRoot() {
        val r = JsonStreamReader("-3.14")
        assertEquals(-3.14, r.nextDouble(), 0.001)
    }

    @Test
    fun zeroAtRoot() {
        val r = JsonStreamReader("0")
        assertEquals(0, r.nextInt())
    }


    // ── nextNumber ──

    @Test
    fun nextNumberReturnsIntForSmallIntegers() {
        val r = JsonStreamReader("42")
        val n = r.nextNumber()
        assertNotNull(n)
        assertTrue(n is Int)
        assertEquals(42, n)
    }

    @Test
    fun nextNumberReturnsLongForLargeIntegers() {
        val r = JsonStreamReader("9223372036854775807")
        val n = r.nextNumber()
        assertNotNull(n)
        assertTrue(n is Long)
        assertEquals(Long.MAX_VALUE, n)
    }

    @Test
    fun nextNumberReturnsDoubleForDecimal() {
        val r = JsonStreamReader("3.14")
        val n = r.nextNumber()
        assertNotNull(n)
        assertTrue(n is Double)
        assertEquals(3.14, (n as Double), 0.001)
    }

    @Test
    fun nextNumberReturnsDoubleForExponent() {
        val r = JsonStreamReader("1e10")
        val n = r.nextNumber()
        assertNotNull(n)
        assertTrue(n is Double)
        assertEquals(1e10, (n as Double), 1.0)
    }

    @Test
    fun nextNumberReturnsNullForNull() {
        val r = JsonStreamReader("null")
        assertNull(r.nextNumber())
    }


    // ── nextString coercion from other types ──

    @Test
    fun nextStringFromNumber() {
        val r = JsonStreamReader("42")
        assertEquals("42", r.nextString())
    }

    @Test
    fun nextStringFromBoolean() {
        val r = JsonStreamReader("true")
        assertEquals("true", r.nextString())
    }

    @Test
    fun nextStringFromNull() {
        val r = JsonStreamReader("null")
        assertEquals("null", r.nextString())
    }


    // ── nextInt / nextLong from decimal numbers ──

    @Test
    fun nextIntFromDecimalWithZeroFraction() {
        val r = JsonStreamReader("5.0")
        assertEquals(5, r.nextInt())
    }

    @Test
    fun nextLongFromDecimalWithZeroFraction() {
        val r = JsonStreamReader("100.0")
        assertEquals(100L, r.nextLong())
    }

    @Test
    fun nextIntFromNonZeroFractionThrows() {
        val r = JsonStreamReader("5.5")
        assertThrows<NumberFormatException> { r.nextInt() }
    }

    @Test
    fun nextLongFromNonZeroFractionThrows() {
        val r = JsonStreamReader("5.5")
        assertThrows<NumberFormatException> { r.nextLong() }
    }


    // ── nextInt / nextLong from quoted strings ──

    @Test
    fun nextIntFromQuotedString() {
        val r = JsonStreamReader("\"99\"")
        assertEquals(99, r.nextInt())
    }

    @Test
    fun nextLongFromQuotedString() {
        val r = JsonStreamReader("\"12345678901\"")
        assertEquals(12345678901L, r.nextLong())
    }

    @Test
    fun nextDoubleFromQuotedString() {
        val r = JsonStreamReader("\"2.718\"")
        assertEquals(2.718, r.nextDouble(), 0.001)
    }


    // ── Number formats ──

    @Test
    fun numberWithExponent() {
        val r = JsonStreamReader("1.5e10")
        assertEquals(1.5e10, r.nextDouble(), 1.0)
    }

    @Test
    fun numberWithPositiveExponent() {
        val r = JsonStreamReader("1E+2")
        assertEquals(100.0, r.nextDouble(), 0.001)
    }

    @Test
    fun numberWithNegativeExponent() {
        val r = JsonStreamReader("1e-3")
        assertEquals(0.001, r.nextDouble(), 0.0001)
    }

    @Test
    fun numberWithUpperCaseExponent() {
        val r = JsonStreamReader("2.5E3")
        assertEquals(2500.0, r.nextDouble(), 0.001)
    }

    @Test
    fun zeroPointZero() {
        val r = JsonStreamReader("0.0")
        assertEquals(0.0, r.nextDouble(), 0.001)
    }

    @Test
    fun negativeZero() {
        val r = JsonStreamReader("-0")
        assertEquals(0, r.nextInt())
    }


    // ── Whole numbers at the limits of their types ──

    @Test
    fun aWholeNumberALongCannotHold_isRefused_notClamped() {
        assertThrows<NumberFormatException> { JsonStreamReader("9223372036854775808").nextLong() }
        assertThrows<NumberFormatException> { JsonStreamReader("1e20").nextLong() }
        assertEquals(Long.MAX_VALUE, JsonStreamReader("9223372036854775807").nextLong())
        assertEquals(1000L, JsonStreamReader("1e3").nextLong())
    }

    @Test
    fun wholeNumbers_keepTheirType_upToItsLimits() {
        // an Int as long as it fits, a Long from the first value that does not
        val largestInt: Number? = JsonStreamReader("2147483647").nextNumber()
        val smallestInt: Number? = JsonStreamReader("-2147483648").nextNumber()
        val aboveInt: Number? = JsonStreamReader("2147483648").nextNumber()
        val belowInt: Number? = JsonStreamReader("-2147483649").nextNumber()
        assertTrue(largestInt is Int && largestInt == Int.MAX_VALUE, "$largestInt")
        assertTrue(smallestInt is Int && smallestInt == Int.MIN_VALUE, "$smallestInt")
        assertTrue(aboveInt is Long && aboveInt == 2147483648L, "$aboveInt")
        assertTrue(belowInt is Long && belowInt == -2147483649L, "$belowInt")

        // the smallest Long, written with an exponent, is still a Long; one step beyond either end is refused
        assertEquals(Long.MIN_VALUE, JsonStreamReader("-9.223372036854775808E18").nextLong())
        assertThrows<NumberFormatException> { JsonStreamReader("9.223372036854775808E18").nextLong() }
        assertThrows<NumberFormatException> { JsonStreamReader("-9.3E18").nextLong() }
    }


    // ── A boolean read as text ──

    @Test
    fun false_readsAsText_andIsSkipped() {
        assertEquals("false", JsonStreamReader("false").nextString())

        val r = JsonStreamReader("[false,1]")
        r.beginArray()
        r.skipValue()
        assertEquals(1, r.nextInt())
        r.endArray()
    }
}
