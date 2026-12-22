package br.com.wdc.framework.api.security

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [PortableCryptoProvider] against published answers, on every target, the JVM too: MD5 (RFC 1321), SHA-256 (FIPS
 * 180-2) and HMAC-SHA256 (RFC 4231), with a key shorter than a block and one longer; and against the platform's
 * provider, which on the JVM is the JCE.
 */
class PortableCryptoProviderTest {

    private val crypto = PortableCryptoProvider()

    @Test
    fun md5_givesTheRfcAnswers() {
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", crypto.md5(ByteArray(0)).hex())
        assertEquals("900150983cd24fb0d6963f7d28e17f72", crypto.md5("abc".encodeToByteArray()).hex())
    }

    @Test
    fun sha256_givesTheFipsAnswers() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", crypto.sha256(ByteArray(0)).hex())
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", crypto.sha256("abc".encodeToByteArray()).hex())
    }

    @Test
    fun hmacSha256_givesTheRfcAnswers_forAKeyShorterThanABlock_andALongerOne() {
        // RFC 4231, test case 2: a 4-byte key
        assertEquals(
            "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843",
            crypto.hmacSha256("Jefe".encodeToByteArray(), "what do ya want for nothing?".encodeToByteArray()).hex(),
        )
        // RFC 4231, test case 6: a 131-byte key, hashed before it is padded
        assertEquals(
            "60e431591ee0b67f0d8a26aacbf5b77f8e0bc6213728c5140546040f0ee37f54",
            crypto.hmacSha256(ByteArray(131) { 0xaa.toByte() }, "Test Using Larger Than Block-Size Key - Hash Key First".encodeToByteArray()).hex(),
        )
    }

    /** The same answers as the platform's provider (on the JVM, the JCE) for every key size around a block. */
    @Test
    fun hmacSha256_answersAsThePlatformProvider_forEveryKeySizeAroundABlock() {
        val platform = platformCryptoProvider()
        // from 1 byte: the JCE refuses an empty key
        for (size in 1..130) {
            val key = ByteArray(size) { (it * 7 + 1).toByte() }
            assertEquals(platform.hmacSha256(key, DATA).hex(), crypto.hmacSha256(key, DATA).hex(), "a key of $size bytes")
        }
    }

    private fun ByteArray.hex(): String = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    private companion object {
        val DATA = "data".encodeToByteArray()
    }
}
