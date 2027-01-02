package br.com.wdc.store.view.compose.util

import br.com.wdc.store.i18n.Language
import br.com.wdc.store.i18n.Messages
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class FormatDateTest {

    private val usEnglish = Messages(Language.EN_US)
    private val brazilianPortuguese = Messages(Language.PT_BR)

    @Test
    fun aDay_isWrittenInTheLanguagesOrder() {
        assertEquals("01/01/1970", formatDate(LocalDate(1970, 1, 1), usEnglish))
        assertEquals("02/29/2024", formatDate(LocalDate(2024, 2, 29), usEnglish))
        assertEquals("12/31/2026", formatDate(LocalDate(2026, 12, 31), usEnglish))
    }

    @Test
    fun followsTheLanguage() {
        assertEquals("02/29/2024", formatDate(date = LocalDate(2024, 2, 29), messages = usEnglish))
        assertEquals("29/02/2024", formatDate(date = LocalDate(2024, 2, 29), messages = brazilianPortuguese))
    }
}
