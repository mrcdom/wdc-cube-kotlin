package br.com.wdc.store.backend

import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64

/**
 * What `security.jwt.secret` must be for the backend to start with it.
 *
 * Everything the backend proves hangs on this one value: it signs the access tokens (HMAC-SHA256), and the keys that
 * encrypt the sessions' private keys, sign the remote view's session ids and let the instances of a cluster recognise
 * each other are derived from it. A short secret can be guessed from one captured token, off line; the text of the
 * example configuration is known to everyone who has read it. Neither is a secret, and a backend that started with one
 * would look protected without being so — so it does not start.
 */
object JwtSecretRule {

    /** The least a secret may be, in bytes of its UTF-8 text: the size of the HMAC-SHA256 key it is used as. */
    const val MIN_BYTES = 32

    /** The value shown, commented out, in `config/application.example.toml`: an example, never a secret. */
    const val EXAMPLE_VALUE = "a-long-random-secret"

    /**
     * Why [secret] is refused, or `null` when it is accepted. The text names the key and the rule, never the value:
     * it goes to the log.
     */
    fun refusalOf(secret: String): String? = when {
        secret.trim() == EXAMPLE_VALUE ->
            "security.jwt.secret is the text of the example configuration, which is no secret: set a random value of " +
                "at least $MIN_BYTES bytes (for example, the output of `openssl rand -hex 32`)"
        secret.toByteArray(StandardCharsets.UTF_8).size < MIN_BYTES ->
            "security.jwt.secret is too short: it must be at least $MIN_BYTES bytes long (for example, the output of " +
                "`openssl rand -hex 32`)"
        else -> null
    }

    /** Refuses a secret that is none ([refusalOf]): the backend does not start with it. */
    fun require(secret: String) {
        refusalOf(secret)?.let { throw IllegalStateException(it) }
    }

    /**
     * A secret made now, for a local run without one (`security.insecure = true`): 48 random bytes, as Base64 (64
     * characters). It lives as long as the process, and is known to no other.
     */
    fun generate(): String = Base64.getEncoder().encodeToString(ByteArray(48).also(SecureRandom()::nextBytes))
}
