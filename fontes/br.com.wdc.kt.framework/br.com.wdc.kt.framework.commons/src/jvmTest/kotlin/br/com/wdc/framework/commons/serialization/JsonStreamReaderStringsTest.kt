package br.com.wdc.framework.commons.serialization

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Reading strings: their escapes, and that what they hold is Unicode text. */
class JsonStreamReaderStringsTest {

    // ── String escape sequences ──

    @Test
    fun stringWithEscapedQuotes() {
        val r = JsonStreamReader(""""say \"hello\""""")
        assertEquals("say \"hello\"", r.nextString())
    }

    @Test
    fun stringWithEscapedBackslash() {
        val r = JsonStreamReader(""""path\\to\\file"""")
        assertEquals("path\\to\\file", r.nextString())
    }

    @Test
    fun stringWithEscapedSlash() {
        val r = JsonStreamReader(""""a\/b"""")
        assertEquals("a/b", r.nextString())
    }

    @Test
    fun stringWithNewlineAndTab() {
        val r = JsonStreamReader(""""line1\nline2\ttab"""")
        assertEquals("line1\nline2\ttab", r.nextString())
    }

    @Test
    fun stringWithCarriageReturn() {
        val r = JsonStreamReader(""""cr\r"""")
        assertEquals("cr\r", r.nextString())
    }

    @Test
    fun stringWithBackspace() {
        val r = JsonStreamReader(""""bs\b"""")
        assertEquals("bs\b", r.nextString())
    }

    @Test
    fun stringWithFormFeed() {
        val r = JsonStreamReader(""""ff\f"""")
        assertEquals("ff\u000C", r.nextString())
    }

    @Test
    fun stringWithUnicodeEscape() {
        val r = JsonStreamReader(""""caf\u00E9"""")
        assertEquals("café", r.nextString())
    }

    @Test
    fun stringWithMultipleUnicodeEscapes() {
        val r = JsonStreamReader(""""\u0048\u0065\u006C\u006C\u006F"""")
        assertEquals("Hello", r.nextString())
    }

    @Test
    fun emptyString() {
        val r = JsonStreamReader("\"\"")
        assertEquals("", r.nextString())
    }

    @Test
    fun stringWithNonAsciiUnicode() {
        val r = JsonStreamReader("\"café ☕ 日本語\"")
        assertEquals("café ☕ 日本語", r.nextString())
    }

    @Test
    fun stringWithMixedEscapesAndUnicode() {
        val r = JsonStreamReader(""""line1\nline2\t\u0041"""")
        assertEquals("line1\nline2\tA", r.nextString())
    }


    // ── Text is Unicode text ──

    @Test
    fun aSurrogatePair_reads() {
        val r = JsonStreamReader("\"a\\ud83d\\ude00b\"")
        assertEquals("a\uD83D\uDE00b", r.nextString())
    }

    @Test
    fun halfOfASurrogatePair_isRefused() {
        for (json in listOf("\"\\ud800\"", "\"a\\udc00\"", "\"\\ud83d x\"", "\"\uD800\"")) {
            assertThrows<IllegalStateException>(json) { JsonStreamReader(json).nextString() }
        }
        assertThrows<IllegalStateException> { JsonStreamReader("{\"\\ud800\":1}").apply { beginObject() }.nextName() }
    }

    @Test
    fun aUnicodeEscape_isFourHexDigits_andNothingElse() {
        assertEquals("A", JsonStreamReader("\"\\u0041\"").nextString())
        assertEquals("\u00e9", JsonStreamReader("\"\\u00E9\"").nextString())
        // a sign was taken as part of the number, and a letter that is no digit failed as a number, not as JSON
        for (json in listOf("\"\\u+041\"", "\"\\u-041\"", "\"\\uZZZZ\"", "\"\\u 041\"", "\"\\u00g1\"")) {
            assertThrows<IllegalStateException>(json) { JsonStreamReader(json).nextString() }
        }
    }

    @Test
    fun aControlCharacter_insideAString_mustBeEscaped() {
        assertEquals("a\nb", JsonStreamReader("\"a\\nb\"").nextString())
        for (raw in listOf("\n", "\t", "\u0000", "\u001f")) {
            // alone, and after an escape (the reader takes another path once it has seen one)
            assertThrows<IllegalStateException> { JsonStreamReader("\"a${raw}b\"").nextString() }
            assertThrows<IllegalStateException> { JsonStreamReader("\"\\\\a${raw}b\"").nextString() }
        }
        // the first character that needs no escape
        assertEquals("a b", JsonStreamReader("\"a b\"").nextString())
    }
}
