package br.com.wdc.framework.auth

import java.nio.charset.StandardCharsets

/**
 * What a `security.jwt.secret` must be to protect the tokens, the sessions and what an application derives from it: at
 * least [MIN_BYTES] bytes, and none of the texts this framework's configurations show, which are public. [AuthSettings]
 * applies it, so every application that signs in gets it; one whose own configurations show other examples refuses
 * them too, with [require]'s `alsoPublic`.
 */
object JwtSecretRule {

    /** The shortest secret accepted, in UTF-8 bytes: the key of HMAC-SHA256. */
    const val MIN_BYTES = 32

    /**
     * The text the framework's example configuration shows (`a-long-random-secret`): public, so it protects nothing.
     * Refused as written, spaces around it included. An application's own examples are its to refuse ([require]'s
     * `alsoPublic`).
     */
    internal val PUBLIC_TEXTS: Set<String> = setOf("a-long-random-secret")

    /**
     * Gives back [secret] when it follows the rule; otherwise throws, saying how to make one. Refuses also
     * [alsoPublic]: the examples an application's own configurations show.
     */
    fun require(secret: String?, vararg alsoPublic: String): String {
        val howTo = ": set [security] jwt.secret in config/application.local.toml, for example with the output of " +
            "`openssl rand -hex 32`"
        if (secret.isNullOrBlank()) {
            throw IllegalStateException("security.jwt.secret is not set$howTo")
        }
        if (secret.trim() in PUBLIC_TEXTS || secret.trim() in alsoPublic) {
            throw IllegalStateException("security.jwt.secret is the example's, which is public$howTo")
        }
        if (secret.toByteArray(StandardCharsets.UTF_8).size < MIN_BYTES) {
            throw IllegalStateException("security.jwt.secret is shorter than $MIN_BYTES bytes$howTo")
        }
        return secret
    }
}
