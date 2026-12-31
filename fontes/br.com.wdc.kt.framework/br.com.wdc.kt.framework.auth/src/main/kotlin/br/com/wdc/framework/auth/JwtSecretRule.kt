package br.com.wdc.framework.auth

import java.nio.charset.StandardCharsets

/**
 * What a `security.jwt.secret` must be to protect the tokens, the sessions and what an application derives from it:
 * at least [MIN_BYTES] bytes of its UTF-8 text, and none of the texts this framework's configurations show, which are
 * public ([PUBLIC_TEXTS]). [AuthSettings] applies it, so every application that signs in gets it; one whose own
 * configurations show other examples refuses them too, with [require]'s `alsoPublic`.
 *
 * A short secret can be guessed from one captured token, off line; an example's text is known to everyone who has read
 * it. Neither is a secret, and a sign-in made with one would look protected without being so.
 */
object JwtSecretRule {

    /** The least a secret may be, in bytes of its UTF-8 text: the size of the HMAC-SHA256 key it is used as. */
    const val MIN_BYTES = 32

    /**
     * The texts this framework's configurations show, the example configuration's among them: public, so they protect
     * nothing. Refused as written, spaces around them included.
     */
    val PUBLIC_TEXTS: Set<String> = setOf("a-long-random-secret")

    private const val HOW_TO = "set a random value of at least $MIN_BYTES bytes (for example, the output of " +
        "`openssl rand -hex 32`)"

    /**
     * Why [secret] is refused, or `null` when it is accepted; [alsoPublic] are the examples the application's own
     * configurations show. The text names the key and the rule, never the value: it goes to the log.
     */
    fun refusalOf(secret: String?, vararg alsoPublic: String): String? = when {
        secret.isNullOrBlank() -> "security.jwt.secret is not set: $HOW_TO"
        secret.trim() in PUBLIC_TEXTS || secret.trim() in alsoPublic ->
            "security.jwt.secret is the text of the example configuration, which is no secret: $HOW_TO"
        secret.toByteArray(StandardCharsets.UTF_8).size < MIN_BYTES ->
            "security.jwt.secret is too short: it must be at least $MIN_BYTES bytes long (for example, the output of " +
                "`openssl rand -hex 32`)"
        else -> null
    }

    /**
     * Gives back [secret] when it follows the rule ([refusalOf]), refusing also [alsoPublic].
     *
     * @throws IllegalStateException when it does not, saying how to make one
     */
    fun require(secret: String?, vararg alsoPublic: String): String {
        refusalOf(secret, *alsoPublic)?.let { throw IllegalStateException(it) }
        return secret!!
    }
}
