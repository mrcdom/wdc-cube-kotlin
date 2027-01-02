package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A list's page counted from 1, and a day, a moment and a time as ISO text: in the address, an event and a scope. */
class PagesAndDaysTest {

    init {
        JsonOutputFactory.installCommon()
    }

    // :: The address

    @Test
    fun aListsPage_goesInTheAddressCountedFromOne_andTheFirstIsLeftOut() {
        val intent = CubeIntent()
        intent.setPageParameter("p", 3)
        assertEquals("3", intent.getParameterAsString("p"))
        assertEquals(3, CubeIntent.parse(intent.toString()).getParameterAsPage("p"))
        intent.setPageParameter("p", 1)
        assertNull(intent.getParameterAsString("p"), "the first page names none")
        intent.setPageParameter("p", 0)
        assertNull(intent.getParameterAsString("p"))
        assertEquals(1, CubeIntent().getParameterAsPage("p"))
        for (typed in listOf("0", "000", "-2", "x", "1.5", "+3", "")) {
            assertEquals(1, CubeIntent.parse("home?p=$typed").getParameterAsPage("p"), typed)
        }
        // a page too large for a number is past any list, as one just below the largest is: the list's last
        for (typed in listOf("2147483647", "2147483648", "99999999999", "9".repeat(40))) {
            assertEquals(Int.MAX_VALUE, CubeIntent.parse("home?p=$typed").getParameterAsPage("p"), typed)
        }
        assertEquals(12, CubeIntent.parse("home?p=0012").getParameterAsPage("p"))
        val past = CubeIntent.parse("home?p=9999").getParameterAsPage("p")
        assertEquals(9999, past, "past the last: the list keeps it within its pages")
    }

    @Test
    fun aDayAMomentAndATime_goInTheAddressAsIso_andATextThatIsNoneIsTheDefault() {
        val intent = CubeIntent()
        intent.setParameter("d", LocalDate(2026, 12, 29))
        intent.setParameter("m", LocalDateTime(2026, 12, 29, 9, 30))
        intent.setParameter("t", LocalTime(9, 30))
        assertEquals("2026-12-29", intent.getParameterAsString("d"))
        assertEquals("2026-12-29T09:30:00", intent.getParameterAsString("m"), "with its seconds")
        assertEquals("09:30:00", intent.getParameterAsString("t"))
        val back = CubeIntent.parse(intent.toString())
        assertEquals(LocalDate(2026, 12, 29), back.getParameterAsDate("d"))
        assertEquals(LocalDateTime(2026, 12, 29, 9, 30), back.getParameterAsDateTime("m"))
        assertEquals(LocalTime(9, 30), back.getParameterAsTime("t"))

        val typed = CubeIntent.parse("home?d=2026-13-45&m=2026-12-29T09:30&t=25:00")
        val today = LocalDate(2026, 1, 15)
        assertEquals(today, typed.getParameterAsDate("d", today), "no real day: the default")
        assertEquals(LocalDateTime(2026, 12, 29, 9, 30), typed.getParameterAsDateTime("m"), "without its seconds")
        assertNull(typed.getParameterAsTime("t"))

        intent.setParameter("d", null as LocalDate?)
        assertNull(intent.getParameterAsString("d"))
    }

    // :: An event

    @Test
    fun aDayAMomentAndATime_areReadFromTheFormData_andATextThatIsNoneIsTheClientsMistake() {
        assertEquals(LocalDate(2026, 12, 29), FormParam.asDate("day").read(mapOf("day" to "2026-12-29")))
        val at = FormParam.asDateTime("at").read(mapOf("at" to "2026-12-29T09:30"))
        assertEquals(LocalDateTime(2026, 12, 29, 9, 30), at)
        assertEquals(LocalTime(9, 30), FormParam.asTime("opens").read(mapOf("opens" to "09:30:00")))
        assertNull(FormParam.asDate("day").read(emptyMap()), "none")
        assertNull(FormParam.asDate("day").read(mapOf("day" to "")), "a cleared input")
        for (wrong in listOf<Any>("2026-13-45", "x", "2026-02-30", 20261229, listOf("2026-12-29"))) {
            assertFailsWith<ClientInputException>(wrong.toString()) {
                FormParam.asDate("day").read(mapOf("day" to wrong))
            }
        }
        assertFailsWith<ClientInputException> { FormParam.asTime("opens").read(mapOf("opens" to "24:00")) }
    }

    private class DiaryScope : Scope() {
        val onMoveTo = eventOf(1, FormParam.asDate("p.day"))
        var startsOn: LocalDate? by field(FormParam.asDate("startsOn"), null)
        var day: LocalDate? by prop(LocalDate(2026, 12, 29))
        var at: LocalDateTime? by prop(LocalDateTime(2026, 12, 29, 9, 30))
        var opens: LocalTime? by prop(LocalTime(8, 0))
    }

    @Test
    fun aFieldMayHoldADay_andAnEventThatSendsNoDayRunsNothing() = runTest {
        val scope = DiaryScope()
        // what the user types goes to a scope of an application
        scope.attachTo(object : CubeApplication() {})
        val moved = mutableListOf<LocalDate?>()
        scope.onMoveTo.bindBody { moved += it }

        scope.sync(mapOf("startsOn" to "2027-01-04"))
        assertEquals(LocalDate(2027, 1, 4), scope.startsOn)
        assertFailsWith<ClientInputException> { scope.sync(mapOf("startsOn" to "2027-01-32")) }
        assertEquals(LocalDate(2027, 1, 4), scope.startsOn, "none of a refused form data is taken")

        scope.dispatch(1, mapOf("p.day" to "2027-01-05"))
        assertFailsWith<ClientInputException> { scope.dispatch(1, mapOf("p.day" to "tomorrow")) }
        assertEquals(listOf<LocalDate?>(LocalDate(2027, 1, 5)), moved)
    }

    // :: A scope

    @Test
    fun aDayAMomentAndATime_goAsOneIsoTextEach_withTheirSeconds() {
        val out = JsonOutputFactory.createStringOutput()
        DiaryScope().write("v:1", out.output)
        val json = out.resultString()
        assertTrue(json.contains("\"day\":\"2026-12-29\""), json)
        assertTrue(json.contains("\"at\":\"2026-12-29T09:30:00\""), json)
        assertTrue(json.contains("\"opens\":\"08:00:00\""), json)
    }
}
