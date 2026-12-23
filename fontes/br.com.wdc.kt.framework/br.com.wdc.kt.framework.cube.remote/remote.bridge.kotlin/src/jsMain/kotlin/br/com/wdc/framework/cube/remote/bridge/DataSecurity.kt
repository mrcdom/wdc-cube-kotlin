package br.com.wdc.framework.cube.remote.bridge

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

/**
 * The session's cipher, the client side of the host's `RemoteDataSecurity`.
 *
 * **The key.** Each connection agrees on its own: the client makes an ephemeral ECDH P-256 pair and sends its public
 * key ([startHandshake], `clientKey`); the host answers with its own (`serverKey`, [completeHandshake]); both derive the
 * AES-256-GCM key from the shared secret with HKDF-SHA256 — the session id as salt, [INFO] as info. No long-lived key:
 * a recorded session cannot be opened later (forward secrecy). Public keys travel as Base64 SubjectPublicKeyInfo.
 *
 * **The values.** Each one gets an IV of its own, random, sent in front of it: `Base64(IV ‖ ciphertext and tag)`.
 *
 * The cryptography is the browser's Web Crypto when the page has it, or a pure JavaScript one on a page served on plain
 * HTTP ([ChannelCrypto], which says what that keeps and what it does not).
 */
class DataSecurity internal constructor(private val crypto: ChannelCrypto) {

    constructor() : this(defaultChannelCrypto())

    companion object {
        /** The HKDF info: what the derived key is for, and the version of this scheme (the host uses the same). */
        const val INFO = "wdc-cube-remote/aes-256-gcm/v1"

        /** How long [b64Cipher] waits for a handshake to finish. */
        private const val KEY_WAIT_MS = 15_000L
    }

    private var agreement: KeyAgreement? = null

    /** The key of the current handshake; replaced by each new one (a reconnection). */
    private var key = CompletableDeferred<ChannelKey>()

    /** Starts a handshake: a new P-256 pair; returns the public key to send as `clientKey`. */
    suspend fun startHandshake(): String {
        if (key.isCompleted) key = CompletableDeferred()
        val started = crypto.newKeyAgreement()
        agreement = started
        return started.publicKey
    }

    /**
     * Ends the handshake with the host's public key ([serverKey]) for the session [sessionId]. When a newer handshake
     * began while the key was being derived, the key is for no connection: it is dropped. Whether it was installed.
     */
    suspend fun completeHandshake(serverKey: String, sessionId: String): Boolean {
        // the handshake this answer is of: a newer one may start (a reconnection) while its key is derived
        val mine = agreement ?: error("No handshake started")
        val derived = mine.deriveKey(serverKey, sessionId)
        // a newer handshake started meanwhile: this key is of a socket that is gone
        if (agreement !== mine) return false
        agreement = null
        if (key.isCompleted) key = CompletableDeferred()
        key.complete(derived)
        return true
    }

    /** Ciphers [text] with a new random IV, in front of the result; Base64. Waits for the handshake if one is running. */
    suspend fun b64Cipher(text: String): String = sessionKey().cipher(text)

    /** Deciphers what [b64Cipher] (or the host) made. */
    suspend fun b64Decipher(b64Text: String): String = sessionKey().decipher(b64Text)

    private suspend fun sessionKey(): ChannelKey = withTimeout(KEY_WAIT_MS) { key.await() }
}
