package br.com.wdc.store.domain.security

/**
 * The key that signs the addresses of the web clients for a user (HMAC, made and checked in the client itself): one per
 * user, made on the first sign-in and kept. The Store's own, not the framework's: only its Compose web and native web
 * clients sign their addresses, so the session's actions hand it out next to the tokens. The Store's
 * [br.com.wdc.framework.domain.security.AuthenticationService] implements it: one service, so a session and its key
 * always come from the same place.
 */
fun interface IntentSignKeys {

    /** The key of [userId], made and kept when the user has none yet. */
    fun of(userId: Long): String
}
