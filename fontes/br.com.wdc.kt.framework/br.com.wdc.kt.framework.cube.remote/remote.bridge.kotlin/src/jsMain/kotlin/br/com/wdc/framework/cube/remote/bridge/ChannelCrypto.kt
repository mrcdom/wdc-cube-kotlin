package br.com.wdc.framework.cube.remote.bridge

import kotlinx.coroutines.await
import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Int8Array
import org.khronos.webgl.Uint8Array
import kotlin.io.encoding.Base64
import kotlin.js.Promise

/**
 * The cryptography of the remote channel, the same as the host's `RemoteDataSecurity`:
 *
 * - **Key agreement**, per connection: an ephemeral ECDH P-256 pair; public keys travel as Base64 of the X.509
 *   SubjectPublicKeyInfo.
 * - **Connection key**: HKDF-SHA256 over the 32-byte ECDH x-coordinate, the session id (UTF-8) as salt and
 *   [DataSecurity.INFO] as info, 32 bytes: an AES-256 key.
 * - **A ciphered value**: AES-256-GCM, 128-bit tag, a random 12-byte IV of its own: `Base64(IV ‖ ciphertext ‖ tag)`.
 *
 * Two implementations with the same parameters, as in the TypeScript bridge and the Java version: Web Crypto
 * ([WebChannelCrypto]), which browsers give only to secure contexts (HTTPS or localhost), and a pure JavaScript one
 * ([NobleChannelCrypto], the `@noble` packages) for a page on plain HTTP. Over plain HTTP the cipher keeps the values from whoever
 * only listens on the network; it does not keep them from whoever can change the traffic, who can change the page's
 * script itself, nor does it authenticate the host's key (TLS does that).
 */
internal interface ChannelCrypto {
    suspend fun newKeyAgreement(): KeyAgreement
}

/** One end of an ephemeral ECDH P-256 agreement. */
internal interface KeyAgreement {
    /** Base64 of the SubjectPublicKeyInfo of this end's public key. */
    val publicKey: String

    /** The connection key, from the peer's public key (Base64 SubjectPublicKeyInfo) and the session id. */
    suspend fun deriveKey(peerPublicKey: String, sessionId: String): ChannelKey
}

/** The key one connection agreed on. */
internal interface ChannelKey {
    /** `Base64(IV ‖ ciphertext ‖ tag)`, with a random IV. */
    suspend fun cipher(text: String): String

    /** Throws for a value that does not authenticate (tampered, or ciphered with another key). */
    suspend fun decipher(value: String): String
}

/** Web Crypto when the page has it (HTTPS or localhost), otherwise the pure JavaScript implementation. */
internal fun defaultChannelCrypto(): ChannelCrypto {
    val subtle: dynamic = js("globalThis.crypto && globalThis.crypto.subtle")
    return if (subtle != null && subtle != undefined) WebChannelCrypto(subtle) else NobleChannelCrypto()
}

private const val IV_SIZE = 12
private const val TAG_SIZE = 16
private const val KEY_SIZE = 32

private fun randomBytes(size: Int): ByteArray {
    val array = Uint8Array(size)
    js("globalThis.crypto").getRandomValues(array)
    return array.toBytes()
}

/** `Base64(iv ‖ sealed)`. */
private fun join(iv: ByteArray, sealed: ByteArray): String = Base64.encode(iv + sealed)

/** The IV and the ciphertext ‖ tag of a ciphered value. */
private fun split(value: String): Pair<ByteArray, ByteArray> {
    val data = Base64.decode(value)
    require(data.size >= IV_SIZE + TAG_SIZE) { "A ciphered value is too short" }
    return data.copyOfRange(0, IV_SIZE) to data.copyOfRange(IV_SIZE, data.size)
}

internal fun ByteArray.toUint8(): Uint8Array {
    val bytes = Int8Array(size)
    bytes.asDynamic().set(this)
    return Uint8Array(bytes.buffer)
}

internal fun Uint8Array.toBytes(): ByteArray =
    Int8Array(buffer, byteOffset, length).unsafeCast<ByteArray>().copyOf()

private fun ArrayBuffer.toBytes(): ByteArray = Int8Array(this).unsafeCast<ByteArray>().copyOf()

// :: Web Crypto

internal class WebChannelCrypto(private val subtle: dynamic) : ChannelCrypto {

    private fun ecdhP256(): dynamic = js("({ name: 'ECDH', namedCurve: 'P-256' })")

    override suspend fun newKeyAgreement(): KeyAgreement {
        val pair: dynamic = subtle.generateKey(ecdhP256(), false, arrayOf("deriveBits")).unsafeCast<Promise<dynamic>>().await()
        val spki = subtle.exportKey("spki", pair.publicKey).unsafeCast<Promise<ArrayBuffer>>().await()
        val privateKey: dynamic = pair.privateKey
        return object : KeyAgreement {
            override val publicKey = Base64.encode(spki.toBytes())

            override suspend fun deriveKey(peerPublicKey: String, sessionId: String): ChannelKey {
                val peer = subtle.importKey("spki", Base64.decode(peerPublicKey).toUint8(), ecdhP256(), false, arrayOf<String>())
                    .unsafeCast<Promise<dynamic>>().await()
                val ecdh: dynamic = js("({ name: 'ECDH' })")
                ecdh.public = peer
                val shared = subtle.deriveBits(ecdh, privateKey, 256).unsafeCast<Promise<ArrayBuffer>>().await()
                val hkdfKey = subtle.importKey("raw", shared, "HKDF", false, arrayOf("deriveKey")).unsafeCast<Promise<dynamic>>().await()
                val hkdf: dynamic = js("({ name: 'HKDF', hash: 'SHA-256' })")
                hkdf.salt = sessionId.encodeToByteArray().toUint8()
                hkdf.info = DataSecurity.INFO.encodeToByteArray().toUint8()
                val aes: dynamic = js("({ name: 'AES-GCM', length: 256 })")
                val key: dynamic = subtle.deriveKey(hkdf, hkdfKey, aes, false, arrayOf("encrypt", "decrypt"))
                    .unsafeCast<Promise<dynamic>>().await()
                return WebKey(subtle, key)
            }
        }
    }

    private class WebKey(private val subtle: dynamic, private val key: dynamic) : ChannelKey {
        override suspend fun cipher(text: String): String {
            val iv = randomBytes(IV_SIZE)
            val sealed = subtle.encrypt(gcm(iv), key, text.encodeToByteArray().toUint8()).unsafeCast<Promise<ArrayBuffer>>().await()
            return join(iv, sealed.toBytes())
        }

        override suspend fun decipher(value: String): String {
            val (iv, sealed) = split(value)
            val plain = subtle.decrypt(gcm(iv), key, sealed.toUint8()).unsafeCast<Promise<ArrayBuffer>>().await()
            return plain.toBytes().decodeToString()
        }

        private fun gcm(iv: ByteArray): dynamic {
            val params: dynamic = js("({ name: 'AES-GCM' })")
            params.iv = iv.toUint8()
            return params
        }
    }
}

// :: Pure JavaScript (@noble), for plain HTTP

/** DER of `SEQUENCE { OID id-ecPublicKey, OID prime256v1 }`, the AlgorithmIdentifier of a P-256 public key. */
private val P256_ALGORITHM = byteArrayOf(
    0x30, 0x13, 0x06, 0x07, 0x2a, 0x86.toByte(), 0x48, 0xce.toByte(), 0x3d, 0x02, 0x01, 0x06, 0x08, 0x2a,
    0x86.toByte(), 0x48, 0xce.toByte(), 0x3d, 0x03, 0x01, 0x07,
)

/** The SubjectPublicKeyInfo of a P-256 point (uncompressed, 65 bytes). */
internal fun encodeSpki(point: ByteArray): ByteArray {
    val bitString = byteArrayOf(0x03, (point.size + 1).toByte(), 0x00)
    val body = P256_ALGORITHM + bitString + point
    return byteArrayOf(0x30, body.size.toByte()) + body
}

/** The P-256 point of a SubjectPublicKeyInfo; throws if it is not a valid P-256 public key. */
internal fun decodeSpki(spki: ByteArray): ByteArray {
    fun fail(): Nothing = throw IllegalArgumentException("Not a P-256 public key")
    if (spki.size < 2 + P256_ALGORITHM.size + 3 || spki[0] != 0x30.toByte() || spki[1].toInt() and 0xff != spki.size - 2) fail()
    for (i in P256_ALGORITHM.indices) if (spki[2 + i] != P256_ALGORITHM[i]) fail()
    val pos = 2 + P256_ALGORITHM.size
    if (spki[pos] != 0x03.toByte() || spki[pos + 1].toInt() and 0xff != spki.size - pos - 2 || spki[pos + 2] != 0.toByte()) fail()
    val point = spki.copyOfRange(pos + 3, spki.size)
    try {
        NobleNist.p256.Point.fromHex(point.toUint8()).assertValidity()
    } catch (_: Throwable) {
        fail()
    }
    return point
}

internal class NobleChannelCrypto : ChannelCrypto {

    override suspend fun newKeyAgreement(): KeyAgreement {
        val p256 = NobleNist.p256
        val secretKey: Uint8Array = p256.utils.randomSecretKey().unsafeCast<Uint8Array>()
        val point = p256.getPublicKey(secretKey, false).unsafeCast<Uint8Array>().toBytes()
        return object : KeyAgreement {
            override val publicKey = Base64.encode(encodeSpki(point))

            override suspend fun deriveKey(peerPublicKey: String, sessionId: String): ChannelKey {
                val peer = decodeSpki(Base64.decode(peerPublicKey))
                // the compressed shared point is 0x02/0x03 ‖ x: the x-coordinate is what ECDH gives; taken as a view of
                // noble's own bytes, which are zeroed once the key is derived
                val point = p256.getSharedSecret(secretKey, peer.toUint8(), true).unsafeCast<Uint8Array>()
                try {
                    val shared: Uint8Array = point.asDynamic().subarray(1, 1 + KEY_SIZE).unsafeCast<Uint8Array>()
                    val key = NobleHkdf.hkdf(
                        NobleSha2.sha256,
                        shared,
                        sessionId.encodeToByteArray().toUint8(),
                        DataSecurity.INFO.encodeToByteArray().toUint8(),
                        KEY_SIZE,
                    )
                    return NobleKey(key)
                } finally {
                    point.asDynamic().fill(0)
                }
            }
        }
    }

    private class NobleKey(private val key: Uint8Array) : ChannelKey {
        override suspend fun cipher(text: String): String {
            val iv = randomBytes(IV_SIZE)
            val sealed = NobleAes.gcm(key, iv.toUint8()).encrypt(text.encodeToByteArray().toUint8()).unsafeCast<Uint8Array>()
            return join(iv, sealed.toBytes())
        }

        override suspend fun decipher(value: String): String {
            val (iv, sealed) = split(value)
            return NobleAes.gcm(key, iv.toUint8()).decrypt(sealed.toUint8()).unsafeCast<Uint8Array>().toBytes().decodeToString()
        }
    }
}
