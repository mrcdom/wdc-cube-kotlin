package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.locale.ClientLocale
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.time.Clock
import kotlin.time.Instant

/** The application holds its client's language and time zone, and the clock of its "now" (ADR 0133). */
class ClientLocaleTest {

    private class App : CubeApplication(emptyList()) {
        val changes = mutableListOf<String>()

        override suspend fun clientLocaleChanged(previous: ClientLocale) {
            changes += "$previous -> $clientLocale"
        }
    }

    private class FixedClock(private val now: Instant) : Clock {
        override fun now(): Instant = now
    }

    @Test
    fun untold_theClientsLocaleIsUnknown_andTheZoneIsTheSystems() {
        val app = App()

        assertEquals(ClientLocale.UNKNOWN, app.clientLocale)
        assertEquals(TimeZoneContext.System.currentTimeZone(), app.timeZone)
    }

    @Test
    fun aChange_isToldOnce_andAValueToldAloneKeepsTheOther() = runTest {
        val app = App()

        app.setClientLocale(ClientLocale("pt-BR", "-03:00"))
        app.setClientLocale(ClientLocale("pt-BR", "-03:00"))
        app.setClientLocale(ClientLocale("it-IT", null))

        assertEquals(ClientLocale("it-IT", "-03:00"), app.clientLocale)
        assertEquals(
            listOf(
                "ClientLocale(language=null, timeZone=null) -> ClientLocale(language=pt-BR, timeZone=-03:00)",
                "ClientLocale(language=pt-BR, timeZone=-03:00) -> " +
                    "ClientLocale(language=it-IT, timeZone=-03:00)",
            ),
            app.changes,
        )
        assertEquals(TimeZoneContext.System.get("-03:00"), app.timeZone)
    }

    @Test
    fun aZoneThatIsNone_leavesTheSystemsZone() = runTest {
        val app = App()

        app.setClientLocale(ClientLocale(null, "Mars/Olympus"))

        assertEquals(TimeZoneContext.System.currentTimeZone(), app.timeZone)
    }

    @Test
    fun aFixedClock_isTheApplicationsUntilTakenAway() = runTest {
        val app = App()
        val fixed = FixedClock(Instant.parse("2026-12-25T23:00:00Z"))

        app.setClock(fixed)
        app.setClientLocale(ClientLocale(null, "UTC"))
        assertSame(fixed, app.clock)
        assertEquals(LocalDate(2026, 12, 25), app.today())

        app.setClientLocale(ClientLocale(null, "+09:00"))
        assertEquals(LocalDate(2026, 12, 26), app.today(), "the zone is always the client's")

        app.setClock(null)
        assertSame(Clock.System, app.clock)
        assertEquals(TimeZoneContext.System.get("+09:00"), app.timeZone)
    }

    @Test
    fun aValueTooLongOrBlank_isNone() {
        assertEquals(ClientLocale.UNKNOWN, ClientLocale("  ", "x".repeat(ClientLocale.MAX_LENGTH + 1)))
        assertEquals(ClientLocale("pt-BR", null), ClientLocale(" pt-BR ", ""))
    }
}
