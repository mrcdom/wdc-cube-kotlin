package br.com.wdc.store.nativeui.web.util

import br.com.wdc.store.i18n.Language
import br.com.wdc.store.i18n.Messages
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class FormatDateTest {

    private val enUs = Messages(Language.EN_US)
    private val ptBr = Messages(Language.PT_BR)

    @Test
    fun showsTheDay_inTheLanguagesOrder() {
        assertEquals("01/01/1970", formatDate(LocalDate(1970, 1, 1), enUs))
        assertEquals("02/29/2024", formatDate(LocalDate(2024, 2, 29), enUs))
        assertEquals("12/31/2026", formatDate(LocalDate(2026, 12, 31), enUs))
    }

    @Test
    fun followsTheLanguage() {
        assertEquals("01/01/1970", formatDate(LocalDate(1970, 1, 1), ptBr))
        assertEquals("29/02/2024", formatDate(LocalDate(2024, 2, 29), ptBr))
        assertEquals("31/12/2026", formatDate(LocalDate(2026, 12, 31), ptBr))
    }
}
