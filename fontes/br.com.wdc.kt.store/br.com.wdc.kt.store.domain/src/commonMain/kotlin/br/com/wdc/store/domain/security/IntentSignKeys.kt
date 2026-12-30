package br.com.wdc.store.domain.security

import br.com.wdc.framework.commons.util.AtomicRef

/**
 * The key that signs the addresses of the web clients for a user (HMAC, made and checked in the client itself): one per
 * user, made on the first call and kept. The Store's own, not the framework's: only its Compose web and native web
 * clients sign their addresses, and they read the key with an action of the Store's after the sign-in
 * (`IntentKeyQuery`).
 */
fun interface IntentSignKeys {

    /** The key of [userId], made and kept when the user has none yet. */
    fun of(userId: Long): String

    companion object {
        /** The keys the server installed with its security; none before. */
        val BEAN = AtomicRef<IntentSignKeys>()
    }
}
