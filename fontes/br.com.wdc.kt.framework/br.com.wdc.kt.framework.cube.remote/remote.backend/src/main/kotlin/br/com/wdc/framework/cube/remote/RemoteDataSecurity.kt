package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.cube.ClientInputException
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * A session's cipher for sensitive values (a password typed in a form), on top of TLS.
 *
 * **The key.** Each connection agrees on its own: the client sends its ECDH P-256 public key (`clientKey`), the host
 * makes a key pair for the session and answers with its public key (`serverKey`), and both derive the AES-256-GCM key
 * from the shared secret with HKDF-SHA256 — the session id as salt, [INFO] as info. Neither side keeps a long-lived
 * key: a recorded session cannot be opened later, even with the server's secrets (forward secrecy). Public keys travel
 * as Base64 SubjectPublicKeyInfo (what Web Crypto exports as `spki`).
 *
 * **The values.** Each one is ciphered with an IV of its own, random, sent in front of it: `Base64(IV ‖ ciphertext and
 * tag)`. One IV for the whole session would let whoever sees two values learn their XOR and forge the tag.
 */
class RemoteDataSecurity(private val sessionId: String) {

    companion object {
        /** Bytes of the IV in front of every ciphered value (the size GCM is made for). */
        const val IV_SIZE = 12

        /** The HKDF info: what the derived key is for, and the version of this scheme. */
        const val INFO = "wdc-cube-remote/aes-256-gcm/v1"

        private const val CURVE = "secp256r1"

        /** The key of a connection of session [sessionId] whose client sent [clientKey] ([Agreement.agree]). */
        internal fun agree(sessionId: String, clientKey: String): Agreed = Agreement.agree(sessionId, clientKey)
        private const val TAG_BITS = 128
    }

    private val random = SecureRandom()

    @Volatile
    private var secret: SecretKeySpec? = null

    /** Whether a handshake ran: values can be ciphered. */
    val ready: Boolean get() = secret != null

    /**
     * Uses [key], agreed by the dispatcher in a connection's handshake ([agree]), from now on; `null` forgets the one
     * before, and nothing is ciphered until the next handshake.
     */
    internal fun useKey(key: ByteArray?) {
        secret = key?.let { SecretKeySpec(it, "AES") }
    }

    /**
     * Agrees on the session's key with the client's public key ([clientKey], Base64 SPKI of a P-256 key) and returns
     * the host's public key for the client, in the same form. A later handshake (a reconnection) replaces the key.
     *
     * The [RemoteDispatcher] does not call it: it agrees each connection's key before it knows whether the session
     * exists, and hands it over. This is the same agreement ([agree]) and the same [useKey], in one call.
     *
     * @throws IllegalArgumentException if [clientKey] is not a P-256 public key in Base64 SPKI; the key before stays
     */
    fun handshake(clientKey: String): String {
        val agreed = agree(sessionId, clientKey)
        useKey(agreed.key)
        return agreed.serverKey
    }

    /** The AES key both ends derive in a handshake, and the host's public key that goes to the client. */
    class Agreed internal constructor(internal val key: ByteArray, val serverKey: String)

    // :: The agreement, as the dispatcher runs it before a session exists

    internal object Agreement {
        private val random = SecureRandom()

        /**
         * The key of a connection of session [sessionId] whose client sent [clientKey].
         *
         * @throws IllegalArgumentException if [clientKey] is not a P-256 public key in Base64 SPKI
         */
        fun agree(sessionId: String, clientKey: String): Agreed {
            val clientPublic = try {
                KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(clientKey)))
            } catch (e: java.security.spec.InvalidKeySpecException) {
                throw IllegalArgumentException("The client's key is not a public key", e)
            }
            val generator = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec(CURVE), random) }
            val serverPair = generator.generateKeyPair()
            val serverPublic = serverPair.public as ECPublicKey
            require(clientPublic is ECPublicKey && clientPublic.params.order == serverPublic.params.order) {
                "The client's key is not a P-256 key"
            }
            val shared = try {
                KeyAgreement.getInstance("ECDH").run {
                    init(serverPair.private)
                    doPhase(clientPublic, true)
                    generateSecret()
                }
            } catch (e: java.security.InvalidKeyException) {
                throw IllegalArgumentException("The client's key does not agree with a P-256 key", e)
            }
            return Agreed(
                key = hkdf(ikm = shared, salt = sessionId.toByteArray(StandardCharsets.UTF_8)),
                serverKey = Base64.getEncoder().encodeToString(serverPublic.encoded),
            )
        }

        /** HKDF-SHA256 (RFC 5869) for a 32-byte key: one block of expansion. */
        private fun hkdf(ikm: ByteArray, salt: ByteArray): ByteArray {
            fun hmac(key: ByteArray, data: ByteArray) =
                Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)
            val prk = hmac(salt, ikm)
            return hmac(prk, INFO.toByteArray(StandardCharsets.UTF_8) + byteArrayOf(1))
        }
    }

    /** Ciphers [binData] with a new random IV, which goes in front of the result. */
    fun cipher(binData: ByteArray): ByteArray {
        val iv = ByteArray(IV_SIZE).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, iv))
        return iv + cipher.doFinal(binData)
    }

    /** Deciphers what [cipher] (or the client) made: the IV, then the ciphertext and its tag. A changed byte fails. */
    fun decipher(binData: ByteArray): ByteArray {
        require(binData.size > IV_SIZE) { "Too short to be a ciphered value" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, binData, 0, IV_SIZE))
        return cipher.doFinal(binData, IV_SIZE, binData.size - IV_SIZE)
    }

    fun b64Cipher(text: String): String =
        Base64.getEncoder().encodeToString(cipher(text.toByteArray(StandardCharsets.UTF_8)))

    /**
     * What the client ciphered with the connection's key.
     *
     * @throws ClientInputException if it does not decipher (not Base64, another key, cut short, or sent before the
     *   handshake): the client's mistake, not a failure of the host
     */
    fun b64Decipher(b64Text: String): String = try {
        String(decipher(Base64.getDecoder().decode(b64Text)), StandardCharsets.UTF_8)
    } catch (e: Exception) {
        throw ClientInputException("a ciphered value does not decipher", e)
    }

    private fun key(): SecretKeySpec = secret ?: throw IllegalStateException("No session key yet: the handshake did not run")
}
