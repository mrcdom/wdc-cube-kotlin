package br.com.wdc.framework.commons.codec

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Base62 as the signatures and session ids use it: digits, then upper case, then lower case; no padding. */
class Base62Test {

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun encode_knownValues_leadingZeroBytesIncluded() {
        assertEquals("", Base62.encodeToString(bytes()))
        assertEquals("z", Base62.encodeToString(bytes(61)))
        assertEquals("10", Base62.encodeToString(bytes(62)))
        assertEquals("47", Base62.encodeToString(bytes(255)))
        assertEquals("48", Base62.encodeToString(bytes(1, 0)))
        assertEquals("4gfFC3", Base62.encodeToString(bytes(255, 255, 255, 255)))
        assertEquals("5TP3P3v", Base62.encodeToString("Hello".encodeToByteArray()))

        // a leading zero byte is a leading '0': two ids that differ only by it stay different
        assertEquals("0", Base62.encodeToString(bytes(0)))
        assertEquals("00", Base62.encodeToString(bytes(0, 0)))
        assertEquals("005", Base62.encodeToString(bytes(0, 0, 5)))
        assertEquals("048", Base62.encodeToString(bytes(0, 1, 0)))
    }

    @Test
    fun decode_givesBackWhatWasEncoded() {
        assertContentEquals(bytes(61), Base62.decodeFromString("z"))
        assertContentEquals(bytes(62), Base62.decodeFromString("10"))
        assertContentEquals(bytes(0, 61), Base62.decodeFromString("0z"))
        assertContentEquals(bytes(), Base62.decodeFromString(""))

        val samples = listOf(
            bytes(0),
            bytes(0, 0, 5),
            bytes(0, 1, 0),
            bytes(255, 255, 255, 255),
            "Hello".encodeToByteArray(),
            ByteArray(32) { (it * 37 + 11).toByte() },
        )
        for (sample in samples) {
            val encoded = Base62.encode(sample)
            assertTrue(Base62.isBase62Encoding(encoded), encoded.decodeToString())
            assertContentEquals(sample, Base62.decode(encoded), encoded.decodeToString())
        }
    }

    @Test
    fun whatIsNotBase62_isRefused() {
        assertTrue(Base62.isBase62Encoding("09AZaz".encodeToByteArray()))
        // the characters just outside each range of the alphabet
        for (outsider in listOf("/", ":", "@", "[", "`", "{", "-", "_", "+", "=", " ", "é")) {
            val text = "a${outsider}b"
            assertFalse(Base62.isBase62Encoding(text.encodeToByteArray()), text)
            assertFailsWith<IllegalArgumentException>(text) { Base62.decodeFromString(text) }
        }
        assertFalse(Base62.isBase62Encoding(null))
        assertNull(Base62.decodeFromString(null))
    }
}
