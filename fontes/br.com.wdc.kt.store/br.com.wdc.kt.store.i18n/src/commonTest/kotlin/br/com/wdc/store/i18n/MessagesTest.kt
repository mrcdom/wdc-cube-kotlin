package br.com.wdc.store.i18n

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime

class MessagesTest {

    @Test
    fun aLanguageTag_matchesItsLanguage_orTheDefault() {
        assertEquals(Language.PT_BR, Language.match("pt-BR"))
        assertEquals(Language.PT_BR, Language.match("pt_BR"))
        assertEquals(Language.PT_BR, Language.match("pt"))
        assertEquals(Language.EN_US, Language.match("en-GB"))
        assertEquals(Language.EN_US, Language.match("fr-FR"))
        assertEquals(Language.EN_US, Language.match(null))
        // by case; an empty tag and any language are the default; a list, by the base of its first tag
        assertEquals(Language.PT_BR, Language.match("PT-br"))
        assertEquals(Language.EN_US, Language.match(""))
        assertEquals(Language.EN_US, Language.match("*"))
        assertEquals(Language.PT_BR, Language.match("pt-PT, en;q=0.8"))
    }

    @Test
    fun aLanguageOf_isTheCatalogsExactTag_orNone() {
        assertEquals(Language.PT_BR, Language.of("pt-BR"))
        assertEquals(Language.EN_US, Language.of(Language.Default.tag))
        for (tag in listOf("pt", "pt_BR", "PT-BR", "fr-FR", "", null)) assertEquals(null, Language.of(tag), "$tag")
    }

    @Test
    fun placeholders_areFilled_andAnUnknownKeyIsItself() {
        val messages = Messages(Language.EN_US)
        assertEquals("Remove Mug from the cart?", messages.text("cart.removeQuestion", "product" to "Mug"))
        assertEquals("Remove {product} from the cart?", messages.text("cart.removeQuestion"))
        assertEquals("no.such.key", messages.text("no.such.key"))
        // an argument given as null shows as nothing, not as "null"
        assertEquals("Remove  from the cart?", messages.text("cart.removeQuestion", "product" to null))
    }

    @Test
    fun aNumber_showsWithTheLanguagesSeparators() {
        val en = Messages(Language.EN_US)
        val pt = Messages(Language.PT_BR)
        assertEquals("Reconnecting in 1,234s...", en.connectionReconnectingInSeconds(1234))
        assertEquals("Reconectando em 1.234s...", pt.connectionReconnectingInSeconds(1234))
        assertEquals("-1,234,567.25", en.numberText("-1234567.25"))
        assertEquals("-1.234.567,25", pt.numberText("-1234567.25"))
        assertEquals("12", en.numberText("12"))
        // a double travels as a plain decimal, a whole one without ".0"
        assertEquals("1,234.5", en.text("connection.reconnectingInSeconds", "seconds" to 1234.5).removePrefix("Reconnecting in ").removeSuffix("s..."))
        assertEquals("3", MessageArgs.number(3.0))
        // the same on every target: no exponent, no trailing zeros
        assertEquals("12345678.5", MessageArgs.number(12345678.5))
        assertEquals("12,345,678.5", en.numberText(MessageArgs.number(12345678.5)))
        assertEquals("0.0001", MessageArgs.number(0.0001))
        assertEquals("1000000000000000", MessageArgs.number(1e15))
        assertEquals("1000000000000000000000", MessageArgs.number(1e21))
        assertEquals("-2.5", MessageArgs.number(-2.50))
        assertEquals("0", MessageArgs.number(-0.0))
        assertEquals("42", MessageArgs.number(42L))
        assertEquals("NaN", MessageArgs.number(Double.NaN))
        // what does not read as a number shows as it is
        assertEquals("1e5", en.numberText("1e5"))
        assertEquals("abc", en.numberText("abc"))
    }

    @Test
    fun aDate_andADateTime_followTheLanguage() {
        val en = Messages(Language.EN_US)
        val pt = Messages(Language.PT_BR)
        assertEquals("12/18/2026", en.dateText("2026-12-18"))
        assertEquals("18/12/2026", pt.dateText("2026-12-18"))
        assertEquals("12/18/2026", en.dateText(MessageArgs.date(LocalDate(2026, 12, 18))))
        // not a date of the calendar, or not ISO: as it is
        assertEquals("2026-02-30", en.dateText("2026-02-30"))
        assertEquals("18/12/2026", en.dateText("18/12/2026"))
        // a date-time shows in the device's time zone
        val at = Instant.parse("2026-12-18T13:40:05Z")
        val local = at.toLocalDateTime(TimeZoneContext.System.currentTimeZone())
        val hour12 = if (local.hour % 12 == 0) 12 else local.hour % 12
        val amPm = if (local.hour < 12) "AM" else "PM"
        val expected = "${local.month.ordinal + 1}".padStart(2, '0') + "/" + "${local.day}".padStart(2, '0') + "/${local.year} $hour12:" +
            "${local.minute}".padStart(2, '0') + " $amPm"
        assertEquals(expected, en.dateTimeText(MessageArgs.dateTime(at)))
        assertEquals(expected, en.dateTimeText("2026-12-18T13:40Z"))
        assertEquals(expected, en.dateTimeText("2026-12-18T10:40:05-03:00"))
        assertEquals("2026-12-18T13:40", en.dateTimeText("2026-12-18T13:40"))
    }

    @Test
    fun aNestedMessage_showsInTheSameLanguage() {
        class Text(override val key: String, override val args: Map<String, Any?> = emptyMap()) : CatalogMessage
        val cause = Text("error.cart.quantityAboveMaximum", mapOf("max" to "1000"))
        val message = Text("error.unexpectedWithCause", mapOf("cause" to cause))
        assertEquals(
            "An unexpected error occurred: A cart holds at most 1,000 of each product: the quantity was kept at that.",
            Messages(Language.EN_US).text(message),
        )
        assertEquals(true, Messages(Language.PT_BR).text(message).contains("1.000"))
    }

    @Test
    fun dates_followTheLanguage() {
        assertEquals("03/07/2026", Messages(Language.EN_US).date(2026, 3, 7))
        assertEquals("07/03/2026", Messages(Language.PT_BR).date(2026, 3, 7))
    }

    @Test
    fun aPluralAndASelect_chooseTheirBranch_inEveryLanguage() {
        // a key the catalog lacks is its own text, so a pattern can be tried on every platform
        val items = "{n, plural, =0 {no items} one {# item} many {# of items} other {# items}}"
        val en = Messages(Language.EN_US)
        val pt = Messages(Language.PT_BR)
        assertEquals("no items", en.text(items, "n" to 0))
        assertEquals("1 item", en.text(items, "n" to 1))
        assertEquals("1.5 items", en.text(items, "n" to 1.5))
        assertEquals("1,000,000 items", en.text(items, "n" to 1_000_000))
        assertEquals("1,5 item", pt.text(items, "n" to 1.5), "in Portuguese, one is 0 and 1, fractions included")
        assertEquals("1.000.000 of items", pt.text(items, "n" to 1_000_000), "and the millions are many")
        val owner = "{g, select, female {Her {n, plural, one {book} other {# books}}} other {Their books}}"
        assertEquals("Her 2 books", en.text(owner, "g" to "female", "n" to 2))
        assertEquals("Their books", en.text(owner, "g" to "x", "n" to 2))
    }
}
