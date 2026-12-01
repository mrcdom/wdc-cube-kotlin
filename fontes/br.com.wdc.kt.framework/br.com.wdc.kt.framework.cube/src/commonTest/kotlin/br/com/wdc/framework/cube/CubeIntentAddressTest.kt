package br.com.wdc.framework.cube

import kotlin.test.Test
import kotlin.test.assertEquals

/** An intent's address is read back the same: what [CubeIntent.toString] writes, [CubeIntent.parse] reads. */
class CubeIntentAddressTest {

    private fun roundTrip(value: String): Any? {
        val intent = CubeIntent.parse("place")
        intent.setParameter("q", value)
        return CubeIntent.parse(intent.toString()).getParameterValue("q")
    }

    @Test
    fun anyText_goesAndComesBack() {
        for (text in listOf("plain", "a b", "a&b=c", "100%", "1+1", "é", "ação", "a😀b", "~*-._", "")) {
            assertEquals(text, roundTrip(text), text)
        }
    }

    @Test
    fun nonAsciiFromTheBrowser_isReadAsUtf8() {
        // a browser percent-encodes what is not ASCII in location.hash
        assertEquals("é", CubeIntent.parse("place?q=%C3%A9").getParameterValue("q"))
        assertEquals("😀", CubeIntent.parse("place?q=%F0%9F%98%80").getParameterValue("q"))
    }

    @Test
    fun anEmptyValue_goesAndComesBack_andANameWithoutValueIsIgnored() {
        val intent = CubeIntent.parse("place?flag&x=1&e=")
        assertEquals(null, intent.getParameterValue("flag"))
        assertEquals("1", intent.getParameterValue("x"))
        assertEquals("", intent.getParameterValue("e"))
    }

    @Test
    fun withoutParameters_theAddressIsThePlace() {
        assertEquals("home", CubeIntent.parse("home").toString())
    }
}
