package br.com.wdc.framework.api.server

import br.com.wdc.framework.commons.locale.ClientLocale
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Instant

class ApiLocalesTest {

    private val store = ApiLocales.of("en-US", "pt-BR", "it-IT").withTimeZone(TimeZone.UTC)

    private fun languageOf(acceptLanguage: String?): String? = store.resolve(ClientLocale(acceptLanguage, null)).language

    @Test
    fun anAcceptLanguage_isReadByItsWeights_theOrderKeptWhenEqual() {
        assertEquals(listOf("it", "pt-BR", "en"), ApiLocales.parseAcceptLanguage("en;q=0.5, it, pt-BR;q=0.8"))
        assertEquals(listOf("pt-BR", "en-US"), ApiLocales.parseAcceptLanguage("pt-BR, en-US"))
    }

    @Test
    fun aRefusedOrWildOrMalformedEntry_isLeftOut() {
        assertEquals(listOf("fr"), ApiLocales.parseAcceptLanguage("de;q=0, *, fr, not a tag, es;q=bad"))
        assertEquals(emptyList(), ApiLocales.parseAcceptLanguage(""))
        assertEquals(emptyList(), ApiLocales.parseAcceptLanguage(null))
    }

    @Test
    fun theFirstLanguageTheServerSpeaks_isTaken() {
        assertEquals("it-IT", languageOf("fr-FR, it-IT;q=0.9, pt-BR;q=0.8"))
        assertEquals("pt-BR", languageOf("PT-br"), "by its case")
    }

    @Test
    fun aLanguageOnlyByItsBase_takesTheServersOfThatBase() {
        assertEquals("pt-BR", languageOf("pt-PT"))
        assertEquals("pt-BR", languageOf("pt"))
        assertEquals("it-IT", languageOf("it-CH"))
    }

    @Test
    fun noLanguageTheServerSpeaks_isTheDefault() {
        assertEquals("en-US", languageOf("ja-JP, ko"))
        assertEquals("en-US", languageOf(null))
        assertEquals("en-US", languageOf("*"))
    }

    @Test
    fun withNoLanguagesListed_theClientsFirstIsTaken() {
        assertEquals("de-AT", ApiLocales.DEFAULT.resolve(ClientLocale("de-AT, en;q=0.5", null)).language)
        assertEquals("en-US", ApiLocales.DEFAULT.resolve(ClientLocale.UNKNOWN).language)
    }

    @Test
    fun aTimeZone_isAnIanaZoneOrAnOffset_orTheServersDefault() {
        assertEquals("America/Sao_Paulo", store.resolve(ClientLocale(null, "America/Sao_Paulo")).timeZone)
        assertEquals("-03:00", store.resolve(ClientLocale(null, "-03:00")).timeZone)
        assertEquals("UTC", store.resolve(ClientLocale(null, "Mars/Olympus")).timeZone)
        assertEquals("UTC", store.resolve(ClientLocale.UNKNOWN).timeZone)
    }

    @Test
    fun aContext_hasTheCallsLanguageZoneAndDay() {
        val clock = object : Clock {
            override fun now(): Instant = Instant.parse("2026-12-25T23:30:00Z")
        }
        val context = ApiContext(null, null, store.withClock(clock), ClientLocale("pt", "Asia/Tokyo"))

        assertEquals("pt-BR", context.language)
        assertEquals(TimeZoneContext.System.get("Asia/Tokyo"), context.zone)
        assertEquals(LocalDate(2026, 12, 26), context.today())
    }
}
