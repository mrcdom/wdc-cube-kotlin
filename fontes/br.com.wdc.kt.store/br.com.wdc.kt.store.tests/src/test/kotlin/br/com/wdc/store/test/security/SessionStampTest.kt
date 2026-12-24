package br.com.wdc.store.test.security

import br.com.wdc.store.persistence.repository.user.UserRepositoryImpl
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** A user's stamp tells its parts apart by their lengths: no shift of text between them gives the same stamp. */
class SessionStampTest {

    @Test
    fun partsThatShiftTheirText_giveAnotherStamp() {
        assertNotEquals(UserRepositoryImpl.sessionStampOf("ab", "c", "v"), UserRepositoryImpl.sessionStampOf("a", "bc", "v"))
        // a NUL, which once separated the parts, is text like any other
        assertNotEquals(UserRepositoryImpl.sessionStampOf("a\u0000b", "c", "v"), UserRepositoryImpl.sessionStampOf("a", "b\u0000c", "v"))
        assertEquals(UserRepositoryImpl.sessionStampOf("jdoe", "CUSTOMER", "v"), UserRepositoryImpl.sessionStampOf("jdoe", "CUSTOMER", "v"))
    }

    @Test
    fun theStamp_isTheSha256OfEachPartAfterItsLength_inBase64() {
        // the same bytes on every port: "4:jdoe", "8:CUSTOMER", "1:v", digested in that order
        val expected = java.util.Base64.getEncoder().encodeToString(
            java.security.MessageDigest.getInstance("SHA-256").digest("4:jdoe8:CUSTOMER1:v".toByteArray()),
        )
        assertEquals(expected, UserRepositoryImpl.sessionStampOf("jdoe", "CUSTOMER", "v"))
    }
}
