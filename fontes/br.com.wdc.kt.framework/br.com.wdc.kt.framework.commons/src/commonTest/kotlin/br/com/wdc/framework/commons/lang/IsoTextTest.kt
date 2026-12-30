package br.com.wdc.framework.commons.lang

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IsoTextTest {

    @Test
    fun aValue_isOneText_withItsSeconds() {
        assertEquals("2026-12-29", IsoText.of(LocalDate(2026, 12, 29)))
        assertEquals("2026-12-29T09:30:00", IsoText.of(LocalDateTime(2026, 12, 29, 9, 30)))
        assertEquals("2026-12-29T09:30:00.5", IsoText.of(LocalDateTime(2026, 12, 29, 9, 30, 0, 500_000_000)))
        assertEquals("09:30:00", IsoText.of(LocalTime(9, 30)))
        assertEquals("09:30:15.000001", IsoText.of(LocalTime(9, 30, 15, 1_000)))
        assertEquals("0042-01-02", IsoText.of(LocalDate(42, 1, 2)))
        assertNull(IsoText.of(null as LocalDate?))
    }

    @Test
    fun aText_readsWithOrWithoutItsSeconds_andIsWrittenAgainAsOne() {
        assertEquals(LocalDate(2026, 12, 29), IsoText.date("2026-12-29"))
        assertEquals(LocalDateTime(2026, 12, 29, 9, 30), IsoText.dateTime("2026-12-29T09:30"))
        assertEquals(LocalDateTime(2026, 12, 29, 9, 30), IsoText.dateTime("2026-12-29T09:30:00"))
        assertEquals(LocalTime(9, 30), IsoText.time("09:30"))
        assertEquals(LocalTime(9, 30, 15, 120_000_000), IsoText.time("09:30:15.12"))
        val moment = IsoText.dateTime("2026-12-29T09:30")
        assertEquals("2026-12-29T09:30:00", IsoText.of(moment), "one text for one moment")
    }

    @Test
    fun aTextThatIsNoRealValue_readsAsNull() {
        val days = listOf(
            null, "", "2026-13-45", "2026-02-30", "2025-02-29", "29/12/2026", "x", "+2026-12-29", "20261-12-29",
            "2026-1-29",
        )
        for (text in days) assertNull(IsoText.date(text), text)
        assertEquals(LocalDate(2024, 2, 29), IsoText.date("2024-02-29"), "a leap day")
        assertNull(IsoText.dateTime("2026-12-29"))
        assertNull(IsoText.dateTime("2026-12-29T25:00"))
        assertNull(IsoText.dateTime("2026-12-29 09:30"))
        assertNull(IsoText.dateTime("2026-12-29T09:30:00Z"), "an instant is no moment of a day")
        for (text in listOf("9:30", "24:00", "23:60", "23:59:60", "09:30:00.", "09:30:00.1234567890", " 09:30")) {
            assertNull(IsoText.time(text), text)
        }
    }
}
