package br.com.wdc.store.test.security

import kotlin.test.assertFailsWith
import br.com.wdc.framework.domain.exception.BusinessException
import br.com.wdc.store.domain.security.JceCryptoProvider
import br.com.wdc.store.domain.security.Scram
import br.com.wdc.store.domain.security.ScramVerifier
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A sign-in proof of the wrong size is a wrong proof: refused, not a failure of the server. */
class ScramProofTest {

    private val scram = Scram(JceCryptoProvider())

    @Test
    fun aProofOfAnotherSize_isRefused() {
        val salt = ByteArray(ScramVerifier.SALT_SIZE) { it.toByte() }
        val verifier = scram.verifier(
            passwordDigest = "digest-of-secret",
            salt = salt,
            iterations = 64,
        )
        val authMessage = Scram.authMessage(
            userName = "john",
            nonce = "nonce-1",
        )
        val salted = scram.saltedPassword(
            passwordDigest = "digest-of-secret",
            salt = salt,
            iterations = 64,
        )
        val right = scram.clientProof(
            saltedPassword = salted,
            authMessage = authMessage,
        )
        fun accepts(proof: ByteArray) = scram.verifyProof(
            verifier = verifier,
            authMessage = authMessage,
            proof = proof,
        )

        assertTrue(accepts(right))
        assertFalse(accepts(ByteArray(0)), "what a proof that is not Base64 is read as")
        assertFalse(accepts(right.copyOf(right.size - 1)), "cut short")
        assertFalse(accepts(right + byteArrayOf(0)), "with a byte more")
    }

    @Test
    fun constantTimeEquals_tellsApartWhatDiffersOnlyInLength() {
        val bytes = byteArrayOf(1, 2, 3)
        fun same(other: ByteArray) = Scram.constantTimeEquals(
            a = bytes,
            b = other,
        )

        assertTrue(same(byteArrayOf(1, 2, 3)))
        assertFalse(same(byteArrayOf(1, 2)), "a prefix is not the same")
        assertFalse(same(byteArrayOf(1, 2, 3, 4)), "nor is something longer")
        assertFalse(same(byteArrayOf(1, 2, 4)))
    }

    @Test
    fun theClient_answersNoChallengeMadeToWeakenItsProof_orToKeepItBusy() {
        // the proof goes out before the server proves anything: one made with a single iteration is cheap to guess
        // the password from, and a count of billions freezes the sign-in on the device
        val salt = java.util.Base64.getEncoder().encodeToString(ByteArray(ScramVerifier.SALT_SIZE) { it.toByte() })
        fun challenge(iterations: Int, salt: String) = br.com.wdc.store.domain.security.ChallengeResult(
            nonce = "nonce",
            salt = salt,
            iterations = iterations,
            expiresAt = kotlin.time.Clock.System.now(),
        )
        scram.respond("fulano", "fulano", challenge(ScramVerifier.DEFAULT_ITERATIONS, salt))
        for (iterations in listOf(1, ScramVerifier.DEFAULT_ITERATIONS - 1, Scram.MAX_ITERATIONS + 1, Int.MAX_VALUE)) {
            assertFailsWith<BusinessException>("$iterations iterations") { scram.respond("fulano", "fulano", challenge(iterations, salt)) }
        }
        val shortSalt = java.util.Base64.getEncoder().encodeToString(ByteArray(ScramVerifier.SALT_SIZE - 1))
        assertFailsWith<BusinessException> { scram.respond("fulano", "fulano", challenge(ScramVerifier.DEFAULT_ITERATIONS, shortSalt)) }
    }
}
