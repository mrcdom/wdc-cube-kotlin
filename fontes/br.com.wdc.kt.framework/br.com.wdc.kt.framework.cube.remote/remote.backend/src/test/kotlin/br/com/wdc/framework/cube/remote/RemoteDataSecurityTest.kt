package br.com.wdc.framework.cube.remote

import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The session's cipher: the ECDH handshake with a client, and an IV of its own for every value. */
class RemoteDataSecurityTest {

    private val random = SecureRandom()

    /**
     * The handshake of [client] with the session of [host], as the dispatcher runs it: the key agreed for the session
     * [sessionId], then handed to the session's cipher.
     */
    private fun handshake(host: RemoteDataSecurity, client: ChannelClient, sessionId: String = "session-1") {
        val agreed = RemoteDataSecurity.agree(sessionId, client.publicKey)
        host.useKey(agreed.key)
        client.agree(agreed.serverKey)
    }

    /** A session and a client that ran the handshake. */
    private fun pair(sessionId: String = "session-1"): Pair<RemoteDataSecurity, ChannelClient> {
        val host = RemoteDataSecurity(sessionId)
        val client = ChannelClient(sessionId)
        handshake(host, client, sessionId)
        return host to client
    }

    @Test
    fun afterTheHandshake_bothSidesHoldTheSameKey() {
        val (host, client) = pair()
        val iv = ByteArray(RemoteDataSecurity.IV_SIZE).also(random::nextBytes)
        assertEquals("jdoe", host.b64Decipher(client.cipher("jdoe", iv)))
        assertEquals("jdoe", client.decipher(host.b64Cipher("jdoe")))
    }

    @Test
    fun theSameValueTwice_isCipheredDifferently_andBothDecipher() {
        val (host, _) = pair()
        val first = host.b64Cipher("the same password")
        val second = host.b64Cipher("the same password")

        assertNotEquals(first, second, "a new IV for each value")
        assertEquals("the same password", host.b64Decipher(first))
        assertEquals("the same password", host.b64Decipher(second))
    }

    @Test
    fun eachHandshake_makesANewKey_soAnOldSessionCannotBeOpened() {
        val (host, client) = pair()
        val old = client.cipher("jdoe", ByteArray(RemoteDataSecurity.IV_SIZE).also(random::nextBytes))

        val reconnected = ChannelClient("session-1")
        handshake(host, reconnected)

        assertFails { host.b64Decipher(old) }
    }

    @Test
    fun theSessionId_isPartOfTheKey() {
        val host = RemoteDataSecurity("session-1")
        val client = ChannelClient("session-2")
        handshake(host, client)
        assertFails { host.b64Decipher(client.cipher("jdoe", ByteArray(12).also(random::nextBytes))) }
    }

    @Test
    fun aChangedByte_isRefused() {
        val (host, _) = pair()
        val bytes = Base64.getDecoder().decode(host.b64Cipher("jdoe"))
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
        assertFails { host.b64Decipher(Base64.getEncoder().encodeToString(bytes)) }
    }

    @Test
    fun aKeyOnAnotherCurve_isRefused() {
        val p384 = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp384r1")) }.generateKeyPair()
        val host = RemoteDataSecurity("session-1")
        assertFails { RemoteDataSecurity.agree("session-1", Base64.getEncoder().encodeToString(p384.public.encoded)) }
        assertFails { host.handshake(Base64.getEncoder().encodeToString(p384.public.encoded)) }
        assertFalse(host.ready)
    }

    @Test
    fun theSessionsOwnHandshake_agreesAsTheDispatcherDoes() {
        val host = RemoteDataSecurity("session-1")
        val client = ChannelClient("session-1")
        client.agree(host.handshake(client.publicKey))
        assertTrue(host.ready)
        assertEquals("jdoe", host.b64Decipher(client.cipher("jdoe")))
        assertEquals("jdoe", client.decipher(host.b64Cipher("jdoe")))

        // a key it cannot read leaves the one before in place
        assertFails { host.handshake("bm90IGEga2V5") }
        assertEquals("jdoe", host.b64Decipher(client.cipher("jdoe")))
    }

    @Test
    fun withoutTheHandshake_nothingIsCiphered() {
        assertFails { RemoteDataSecurity("session-1").b64Cipher("jdoe") }
    }

    @Test
    fun sessionIds_andAddresses_areSignedByTheHostAlone() {
        val id = TEST_SECURITY.newSessionId()
        assertTrue(TEST_SECURITY.isSessionId(id))
        assertFalse(TEST_SECURITY.isSessionId(id.substringBefore('.') + ".forged"))
        assertFalse(TEST_SECURITY.isSessionId("no-signature"))

        val signature = TEST_SECURITY.signAddress("home?pr-id=1")
        assertTrue(TEST_SECURITY.verifyAddress("home?pr-id=1", signature))
        assertFalse(TEST_SECURITY.verifyAddress("home?pr-id=2", signature))
    }

    @Test
    fun whatDoesNotDecipher_isTheClientsMistake() {
        val (host, client) = pair()
        val good = client.cipher("jdoe", ByteArray(RemoteDataSecurity.IV_SIZE).also(random::nextBytes))
        for (bad in listOf("", "not base64 !!", "AAAA", good.dropLast(4), good.reversed())) {
            kotlin.test.assertFailsWith<br.com.wdc.framework.cube.ClientInputException>(bad) { host.b64Decipher(bad) }
        }
        // before any handshake too
        kotlin.test.assertFailsWith<br.com.wdc.framework.cube.ClientInputException> { RemoteDataSecurity("session-9").b64Decipher(good) }
    }
}
