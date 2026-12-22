package br.com.wdc.framework.cube.remote.bridge

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.js.Promise
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertIs
import kotlin.test.assertNotEquals

/**
 * The session's cipher in the browser, with the real Web Crypto and with the pure JavaScript one of a page on plain
 * HTTP: two sides that ran the ECDH handshake with each other hold the same key, whichever each one uses (the host does
 * the same derivation; its own test checks it against a JCA client).
 */
class DataSecurityTest {

    private suspend fun handshake(sessionId: String = "session-1"): Pair<DataSecurity, DataSecurity> {
        val client = DataSecurity()
        val host = DataSecurity()
        val clientKey = client.startHandshake()
        val hostKey = host.startHandshake()
        client.completeHandshake(hostKey, sessionId)
        host.completeHandshake(clientKey, sessionId)
        return client to host
    }

    @Test
    fun thePublicKey_isAP256SubjectPublicKeyInfo() = runTest {
        // DER of an uncompressed P-256 point in SPKI: 91 bytes
        assertEquals(91, Base64.decode(DataSecurity().startHandshake()).size)
    }

    @Test
    fun afterTheHandshake_bothSidesHoldTheSameKey_andEachValueHasItsOwnIV() = runTest {
        val (client, host) = handshake()
        val first = client.b64Cipher("jdoe")
        val second = client.b64Cipher("jdoe")

        assertNotEquals(first, second)
        assertNotEquals(Base64.decode(first).copyOf(12).toList(), Base64.decode(second).copyOf(12).toList())
        assertEquals("jdoe", host.b64Decipher(first))
        assertEquals("jdoe", host.b64Decipher(second))
    }

    @Test
    fun aHandshakeThatEndsLate_doesNotTakeThePlaceOfTheNewerOne() = runTest {
        val client = DataSecurity()
        val hostOfTheOldSocket = DataSecurity()
        val host = DataSecurity()
        client.startHandshake()
        val oldHostKey = hostOfTheOldSocket.startHandshake()

        // the answer of a socket that dropped is still being worked on when the next socket starts its handshake
        val late = launch(start = CoroutineStart.UNDISPATCHED) {
            runCatching {
                client.completeHandshake(
                    serverKey = oldHostKey,
                    sessionId = "session-1",
                )
            }
        }
        val clientKey = client.startHandshake()
        val hostKey = host.startHandshake()
        late.join()

        // the key in use is the one agreed on the new socket
        client.completeHandshake(
            serverKey = hostKey,
            sessionId = "session-1",
        )
        host.completeHandshake(
            serverKey = clientKey,
            sessionId = "session-1",
        )
        assertEquals("jdoe", host.b64Decipher(client.b64Cipher("jdoe")))
    }

    @Test
    fun theSessionId_isPartOfTheKey() = runTest {
        val client = DataSecurity()
        val host = DataSecurity()
        val clientKey = client.startHandshake()
        val hostKey = host.startHandshake()
        client.completeHandshake(hostKey, "session-1")
        host.completeHandshake(clientKey, "session-2")
        val ciphered = client.b64Cipher("jdoe")
        assertFails { host.b64Decipher(ciphered) }
    }

    @Test
    fun aChangedByte_isRefused() = runTest {
        val (client, host) = handshake()
        val bytes = Base64.decode(client.b64Cipher("jdoe"))
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
        assertFails { host.b64Decipher(Base64.encode(bytes)) }
    }

    // :: The pure JavaScript cryptography (a page on plain HTTP)

    private val web get() = WebChannelCrypto(js("globalThis.crypto.subtle"))

    private suspend fun agree(client: ChannelCrypto, host: ChannelCrypto, sessionId: String = "session-1"): Pair<DataSecurity, DataSecurity> {
        val a = DataSecurity(client)
        val b = DataSecurity(host)
        val aKey = a.startHandshake()
        val bKey = b.startHandshake()
        a.completeHandshake(bKey, sessionId)
        b.completeHandshake(aKey, sessionId)
        return a to b
    }

    @Test
    fun thePureJavaScriptCryptography_agreesWithWebCrypto_eitherWay() = runTest {
        for ((client, host) in listOf(NobleChannelCrypto() to web, web to NobleChannelCrypto(), NobleChannelCrypto() to NobleChannelCrypto())) {
            val (a, b) = agree(client, host)
            assertEquals("pässwörd 🔑", b.b64Decipher(a.b64Cipher("pässwörd 🔑")))
            assertEquals("", a.b64Decipher(b.b64Cipher("")))
        }
    }

    @Test
    fun withThePureJavaScriptCryptography_theSessionId_isPartOfTheKey() = runTest {
        val a = DataSecurity(NobleChannelCrypto())
        val b = DataSecurity(web)
        val aKey = a.startHandshake()
        val bKey = b.startHandshake()
        a.completeHandshake(bKey, "session-1")
        b.completeHandshake(aKey, "session-2")
        val ciphered = a.b64Cipher("jdoe")
        assertFails { b.b64Decipher(ciphered) }
    }

    @Test
    fun thePureJavaScriptPublicKey_isTheSubjectPublicKeyInfoWebCryptoReads() = runTest {
        val spki = Base64.decode(NobleChannelCrypto().newKeyAgreement().publicKey)
        val subtle: dynamic = js("globalThis.crypto.subtle")
        val key: dynamic = subtle.importKey("spki", spki.toUint8(), js("({ name: 'ECDH', namedCurve: 'P-256' })"), true, arrayOf<String>())
            .unsafeCast<Promise<dynamic>>().await()
        val again = subtle.exportKey("spki", key).unsafeCast<Promise<org.khronos.webgl.ArrayBuffer>>().await()
        assertEquals(spki.toList(), org.khronos.webgl.Int8Array(again).unsafeCast<ByteArray>().toList())
    }

    @Test
    fun thePureJavaScriptCryptography_refusesAChangedValue_andAKeyOffTheCurve() = runTest {
        val (a, b) = agree(NobleChannelCrypto(), web)
        val bytes = Base64.decode(b.b64Cipher("jdoe"))
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
        assertFails { a.b64Decipher(Base64.encode(bytes)) }
        assertFails { a.b64Decipher(Base64.encode(ByteArray(27))) }

        val spki = Base64.decode(web.newKeyAgreement().publicKey)
        val offCurve = spki.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertFails { decodeSpki(offCurve) }
        assertFails { decodeSpki(spki.copyOfRange(1, spki.size)) }
    }

    @Test
    fun theCryptography_isWebCryptoWhenThePageHasIt_andPureJavaScriptWhenNot() {
        assertIs<WebChannelCrypto>(defaultChannelCrypto())
        js("Object.defineProperty(globalThis.crypto, 'subtle', { value: undefined, configurable: true })")
        try {
            assertIs<NobleChannelCrypto>(defaultChannelCrypto())
        } finally {
            js("delete globalThis.crypto.subtle")
        }
    }
}
