package br.com.wdc.store.test

import br.com.wdc.framework.domain.security.LoginKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The login as a sign-in compares it: one key for every way of typing it. */
class LoginKeyTest {

    @Test
    fun aLogin_isComparedWithoutTheSpacesAround_inLowerCase() {
        assertEquals("jdoe", LoginKey.of(" JDoe "))
        assertEquals("jdoe", LoginKey.of("\tjdoe\n"))
    }

    @Test
    fun theNoBreakSpacesAround_goAsAnyOtherSpace() {
        // U+00A0, U+2007 and U+202F: a login pasted from a formatted page may carry them
        assertEquals("jdoe", LoginKey.of("\u00A0JDoe\u2007"))
        assertEquals("jdoe", LoginKey.of("\u202Fjdoe\u00A0"))
    }

    @Test
    fun theSpacesInside_stay() {
        assertEquals("j doe", LoginKey.of(" J Doe "))
    }
}
