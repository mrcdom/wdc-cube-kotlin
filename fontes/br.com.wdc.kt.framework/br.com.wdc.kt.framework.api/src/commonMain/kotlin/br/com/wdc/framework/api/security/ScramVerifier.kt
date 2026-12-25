package br.com.wdc.framework.api.security

import kotlin.io.encoding.Base64

/**
 * The stored form of a password: a SCRAM-SHA-256 verifier, in PostgreSQL's encoding —
 * `SCRAM-SHA-256$<iterations>:<salt>$<StoredKey>:<ServerKey>`, each binary part in Base64.
 */
class ScramVerifier(val iterations: Int, val salt: ByteArray, val storedKey: ByteArray, val serverKey: ByteArray) {

    fun encode(): String =
        "$MECHANISM\$$iterations:${Base64.encode(salt)}\$${Base64.encode(storedKey)}:${Base64.encode(serverKey)}"

    companion object {

        const val MECHANISM = "SCRAM-SHA-256"

        /**
         * The iteration count of new verifiers: RFC 7677's minimum and PostgreSQL's default. Every client derives the
         * key in its own code, on the user's device; a verifier keeps its own count, so it can be raised later.
         */
        const val DEFAULT_ITERATIONS = 4096

        /** Bytes of a new salt. */
        const val SALT_SIZE = 16

        /** Reads a stored verifier; `null` when [text] is not one. */
        fun parse(text: String?): ScramVerifier? {
            val parts = text?.trim()?.split('$') ?: return null
            if (parts.size != 3 || parts[0] != MECHANISM) return null
            val (iterations, salt) = parts[1].split(':').takeIf { it.size == 2 } ?: return null
            val (storedKey, serverKey) = parts[2].split(':').takeIf { it.size == 2 } ?: return null
            // a verifier made with no iterations, or a number that does not read, is no verifier
            val rounds = iterations.toIntOrNull()?.takeIf { it > 0 } ?: return null
            return try {
                ScramVerifier(rounds, Base64.decode(salt), Base64.decode(storedKey), Base64.decode(serverKey))
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}
