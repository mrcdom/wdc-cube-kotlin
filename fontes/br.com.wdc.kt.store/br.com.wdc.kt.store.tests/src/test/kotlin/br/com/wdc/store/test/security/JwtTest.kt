package br.com.wdc.store.test.security

import br.com.wdc.store.persistence.security.JwtUtil
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The access token: only the server's secret signs one, and only an untouched, unexpired one is read. */
class JwtTest {

    private companion object {
        const val SECRET = "jwt-test-secret-0123456789-0123456789"
    }

    private fun token(
        userId: Long = 7L,
        ttl: Duration = Duration.ofMinutes(30),
        secret: String = SECRET,
    ): String = JwtUtil.create(
        sessionId = "session-1",
        userId = userId,
        userName = "fulano",
        ttl = ttl,
        secret = secret,
    )

    private fun read(token: String?) = JwtUtil.validate(
        token = token,
        secret = SECRET,
    )

    @Test
    fun aToken_isReadBackAsWhatItWasMadeWith() {
        val before = Instant.now()

        val claims = assertNotNull(read(token()))

        assertEquals("session-1", claims.sessionId)
        assertEquals(7L, claims.userId)
        assertEquals("fulano", claims.userName)
        // the expiry is kept in whole seconds
        val expected = before.plus(Duration.ofMinutes(30))
        assertTrue(!claims.expiresAt.isBefore(expected.minusSeconds(1)), "expires ${claims.expiresAt}")
        assertTrue(!claims.expiresAt.isAfter(expected.plusSeconds(5)), "expires ${claims.expiresAt}")
    }

    @Test
    fun aTokenSignedWithAnotherSecret_isRefused() {
        assertNull(read(token(secret = "another-secret-0123456789-0123456789")))
    }

    @Test
    fun aTokenWhosePayloadWasChanged_isRefused() {
        val (header, _, signature) = token(userId = 7L).split(".")
        val (_, payloadOfAnother, _) = token(userId = 1L).split(".")

        assertNull(read("$header.$payloadOfAnother.$signature"), "the signature is of another payload")
        assertNull(read("$header.$payloadOfAnother."), "and no signature is no better")
    }

    @Test
    fun anExpiredToken_isRefused() {
        assertNull(read(token(ttl = Duration.ofSeconds(-5))))
    }

    @Test
    fun whatIsNotAToken_isRefused() {
        val (header, payload, signature) = token().split(".")

        assertNull(read(null))
        assertNull(read(""))
        assertNull(read("   "))
        assertNull(read("$header.$payload"))
        assertNull(read("$header.$payload.$signature.more"))
        assertNull(read("not a token at all"))
    }
}
