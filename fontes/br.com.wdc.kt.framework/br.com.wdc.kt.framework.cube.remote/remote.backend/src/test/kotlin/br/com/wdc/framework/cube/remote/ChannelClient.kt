package br.com.wdc.framework.cube.remote

import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The client's side, as the browser bridges do it with Web Crypto: an ephemeral P-256 pair, then HKDF. */
internal class ChannelClient(private val sessionId: String) {
    private val pair: KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        .generateKeyPair()
    val publicKey: String = Base64.getEncoder().encodeToString(pair.public.encoded)
    lateinit var key: SecretKeySpec

    fun agree(serverKey: String) {
        val serverPublic = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(serverKey)))
        val shared = KeyAgreement.getInstance("ECDH").run {
            init(pair.private)
            doPhase(serverPublic, true)
            generateSecret()
        }
        fun hmac(k: ByteArray, d: ByteArray) = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(k, "HmacSHA256")) }.doFinal(d)
        val prk = hmac(sessionId.toByteArray(), shared)
        key = SecretKeySpec(hmac(prk, RemoteDataSecurity.INFO.toByteArray() + byteArrayOf(1)), "AES")
    }

    fun cipher(text: String, iv: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        return Base64.getEncoder().encodeToString(iv + cipher.doFinal(text.toByteArray()))
    }

    /** [text] ciphered with a fresh IV, as the bridges do it. */
    fun cipher(text: String): String = cipher(text, ByteArray(12).also(SecureRandom()::nextBytes))

    fun decipher(b64: String): String {
        val data = Base64.getDecoder().decode(b64)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, 12))
        return String(cipher.doFinal(data, 12, data.size - 12))
    }
}
