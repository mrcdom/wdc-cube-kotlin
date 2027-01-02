package br.com.wdc.framework.cube.remote.bridge

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** How a scope's values read: a list of texts, its items that are none included, and a day, a moment, a time. */
class RemoteScopeTest {

    private val scope = RemoteScope(JSON.parse<dynamic>("""{"levels": ["INFO", null, "ERROR"], "names": ["a"]}"""))

    @Test
    fun aNullItem_readsAsNull_inItsPlace() {
        assertEquals(listOf("INFO", null, "ERROR"), scope.nullableStrings("levels"))
        assertEquals(listOf("a"), scope.nullableStrings("names"))
    }

    @Test
    fun anAbsentList_isEmpty() {
        assertEquals(emptyList(), scope.nullableStrings("missing"))
    }

    @Test
    fun aDayAMomentAndATime_readTyped_andATextThatIsNoneIsNull() {
        val days = RemoteScope(
            JSON.parse<dynamic>(
                """{"day": "2026-12-29", "at": "2026-12-29T09:30:00", "opens": "08:00:00", """ +
                    """"bad": "2026-02-30", "n": 3}""",
            ),
        )
        assertEquals(LocalDate(2026, 12, 29), days.date("day"))
        assertEquals(LocalDateTime(2026, 12, 29, 9, 30), days.dateTime("at"))
        assertEquals(LocalTime(8, 0), days.time("opens"))
        assertNull(days.date("bad"))
        assertNull(days.date("n"), "a number is no day")
        assertNull(days.date("missing"))
    }
}
