package br.com.wdc.store.test.security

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
}
