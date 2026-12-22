package br.com.wdc.framework.api.security

import java.security.SecureRandom

/**
 * What the server stores for a password: a SCRAM-SHA-256 verifier with a fresh random salt ([ScramVerifier.encode]).
 * The only place that makes one: an app's user writes, seed data and migrations use it.
 */
object PasswordVerifiers {

    private val crypto = JceCryptoProvider()
    private val scram = Scram(crypto)
    private val random = SecureRandom()

    /** The verifier of a password as the user typed it. */
    fun fromPassword(plain: String, iterations: Int = ScramVerifier.DEFAULT_ITERATIONS): String =
        fromDigest(PasswordUtil.hashPassword(plain, crypto), iterations)

    /** The verifier of a password known only by its old MD5 digest ([PasswordUtil.hashPassword]). */
    fun fromDigest(digest: String, iterations: Int = ScramVerifier.DEFAULT_ITERATIONS): String {
        val salt = ByteArray(ScramVerifier.SALT_SIZE).also(random::nextBytes)
        return scram.verifier(digest.trim(), salt, iterations).encode()
    }
}
