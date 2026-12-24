package br.com.wdc.framework.cube

import com.ionspin.kotlin.bignum.decimal.BigDecimal
import com.ionspin.kotlin.bignum.integer.BigInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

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

    @Test
    fun aList_repeatsTheName_andComesBackAsAList() {
        val intent = CubeIntent.parse("place")
        intent.setParameter(
            name = "tag",
            value = listOf("a", null, "b c"),
        )
        intent.setParameter(
            name = "n",
            value = arrayOf<Any?>(1, null, 2),
        )
        assertEquals("place?tag=a&tag=b%20c&n=1&n=2", intent.toString(), "an element that is null is left out")

        val back = CubeIntent.parse(intent.toString())
        assertEquals(listOf("a", "b c"), back.getParameterValue("tag"))
        assertEquals(listOf("1", "2"), back.getParameterValue("n"))

        // with nothing to write, the address is the place alone
        val empty = CubeIntent.parse("place")
        empty.setParameter(
            name = "tag",
            value = listOf<String?>(null),
        )
        assertEquals("place", empty.toString())
    }

    @Test
    fun whatAnAddressTakesAsIs_isNotEscaped_andTheRestGoesByItsUtf8Bytes() {
        // the address is what the host signs and the browser shows: its exact text matters, not only the round trip
        val intent = CubeIntent.parse("place")
        intent.setParameter(
            name = "q",
            value = "AZaz09-_.~",
        )
        assertEquals("place?q=AZaz09-_.~", intent.toString())

        // the characters right outside each range, a space and one that takes two bytes
        intent.setParameter(
            name = "q",
            value = "@[`{/:* é",
        )
        assertEquals("place?q=%40%5B%60%7B%2F%3A%2A%20%C3%A9", intent.toString())
    }

    @Test
    fun anEscape_isReadWithHexDigitsOfEitherCase() {
        assertEquals("JOjo9", CubeIntent.parse("place?q=%4A%4F%6a%6f%39").getParameterValue("q"))
        assertEquals("ï", CubeIntent.parse("place?q=%C3%AF").getParameterValue("q"))
        assertEquals("ï", CubeIntent.parse("place?q=%c3%af").getParameterValue("q"))
    }

    @Test
    fun aPercentNotFollowedByTwoHexDigits_standsForItself() {
        // as in an address typed by hand or cut short
        val atTheEnd = CubeIntent.parse("place?x=1&q=100%")
        assertEquals("1", atTheEnd.getParameterValue("x"))
        assertEquals("100%", atTheEnd.getParameterValue("q"))

        assertEquals("a%4", CubeIntent.parse("place?q=a%4").getParameterValue("q"))
        assertEquals("50% off", CubeIntent.parse("place?q=50%+off").getParameterValue("q"))
        assertEquals("%zzA", CubeIntent.parse("place?q=%zz%41").getParameterValue("q"))
        assertEquals("caf%C", CubeIntent.parse("place?q=caf%C").getParameterValue("q"))
        assertEquals("val", CubeIntent.parse("place?%6Bey=val").getParameterValue("key"))

        // a character of two bytes whose second byte never came whole loses neither its parameter nor the others
        val halfACharacter = CubeIntent.parse("place?x=1&q=%C3%A")
        assertEquals("1", halfACharacter.getParameterValue("x"))
        assertNotNull(halfACharacter.getParameterValue("q"))
    }

    @Test
    fun aNumberThatDoesNotRead_isTheDefault_orNone() {
        // an id comes from the address, which anyone can type: what is no number is as good as absent
        val intent = CubeIntent.parse("place?id=7&page=x")
        assertEquals(7L, intent.getParameterAsLong("id"))
        assertEquals(7, intent.getParameterAsInteger("id"))
        assertNull(intent.getParameterAsLong("page"))
        assertNull(intent.getParameterAsInteger("page"))
        assertNull(intent.getParameterAsLong("absent"))
        assertNull(intent.getParameterAsInteger("absent"))

        val longOrDefault = intent.getParameterAsLong(
            name = "page",
            defaultValue = 3L,
        )
        assertEquals(3L, longOrDefault)
        val intOrDefault = intent.getParameterAsInteger(
            name = "page",
            defaultValue = 3,
        )
        assertEquals(3, intOrDefault)
    }

    @Test
    fun removingAParameter_givesWhatItHeld_andTheAddressNoLongerCarriesIt() {
        val intent = CubeIntent.parse("place?sign=abc&x=1")
        assertEquals("abc", intent.removeParameter("sign"))
        assertNull(intent.removeParameter("sign"))
        assertEquals("place?x=1", intent.toString())
    }

    @Test
    fun aRepeatedName_keepsEveryValue_andTheGettersReadTheFirst() {
        val intent = CubeIntent.parse("place?id=7&id=9&name=a&name=b")
        assertEquals(listOf("7", "9"), intent.getParameterValue("id"))
        assertEquals(7L, intent.getParameterAsLong("id"))
        assertEquals(7, intent.getParameterAsInteger("id"))
        assertEquals(7.0, intent.getParameterAsDouble("id"))
        assertEquals("a", intent.getParameterAsString("name"))
        assertEquals('a', intent.getParameterAsCharacter("name"))
        assertEquals(BigInteger.fromInt(7), intent.getParameterAsBigInteger("id"))
        assertEquals(BigDecimal.fromInt(7), intent.getParameterAsBigDecimal("id"))
    }

    @Test
    fun aNameSetAsAnArray_readsItsFirstValue_andAnEmptyOneTheDefault() {
        val intent = CubeIntent()
        intent.setParameter("name", arrayOf("a", "b"))
        intent.setParameter("id", longArrayOf(7L, 9L))
        intent.setParameter("flags", intArrayOf())
        intent.setParameter("set", linkedSetOf(3, 4))
        assertEquals("a", intent.getParameterAsString("name"))
        assertEquals(7L, intent.getParameterAsLong("id"))
        assertEquals(-1, intent.getParameterAsInteger("flags", -1))
        assertEquals(3, intent.getParameterAsInteger("set"))
    }

    @Test
    fun theQueryString_isWhatTheAddressWritesAfterItsQuestionMark() {
        val intent = CubeIntent.parse("book?bk-id=7&q=a%20b")
        assertEquals("bk-id=7&q=a%20b", intent.queryString)
        assertEquals("book?" + intent.queryString, intent.toString())
        assertEquals("", CubeIntent.parse("book").queryString)
    }
}
