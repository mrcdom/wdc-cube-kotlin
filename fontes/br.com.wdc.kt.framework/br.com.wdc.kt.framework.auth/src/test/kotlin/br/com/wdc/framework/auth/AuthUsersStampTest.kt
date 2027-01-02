package br.com.wdc.framework.auth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** A user's stamp tells its parts apart by their lengths: no shift of text between them gives the same stamp. */
class AuthUsersStampTest {

    @Test
    fun partsThatShiftTheirText_giveAnotherStamp() {
        assertNotEquals(AuthUsers.stamp("ab", "c", "v"), AuthUsers.stamp("a", "bc", "v"))
        // a NUL, which once separated the parts, is text like any other
        assertNotEquals(AuthUsers.stamp("a\u0000b", "c", "v"), AuthUsers.stamp("a", "b\u0000c", "v"))
        assertEquals(AuthUsers.stamp("jdoe", "CUSTOMER", "v"), AuthUsers.stamp("jdoe", "CUSTOMER", "v"))
    }

    @Test
    fun theStamp_isTheSha256OfEachPartAfterItsLength_inBase64() {
        // the same bytes on every port: "4:jdoe", "8:CUSTOMER", "1:v", digested in that order
        val expected = java.util.Base64.getEncoder().encodeToString(
            java.security.MessageDigest.getInstance("SHA-256").digest("4:jdoe8:CUSTOMER1:v".toByteArray()),
        )
        assertEquals(expected, AuthUsers.stamp("jdoe", "CUSTOMER", "v"))
    }
}
