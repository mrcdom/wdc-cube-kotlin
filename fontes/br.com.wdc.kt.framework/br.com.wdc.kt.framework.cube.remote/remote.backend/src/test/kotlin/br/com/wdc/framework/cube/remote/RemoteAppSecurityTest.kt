package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.codec.Base62
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The host's session ids: signed, and never written to a log whole. */
class RemoteAppSecurityTest {

    @Test
    fun aSessionId_isSigned_andALogShowsOnlyTheStartOfIt() {
        val id = RemoteAppSecurity.newSessionId()
        assertTrue(RemoteAppSecurity.isSessionId(id))

        val logged = RemoteAppSecurity.logName(id)
        assertEquals(id.take(8) + "…", logged)
        assertFalse(RemoteAppSecurity.isSessionId(logged), "what a log shows does not open the session")
    }

    @Test
    fun anIdWithNoRandomPart_orWithAPartTooMany_isNoSessionId_evenWithTheHostsSignature() {
        assertFalse(RemoteAppSecurity.isSessionId("." + RemoteAppSecurity.sign("")))
        assertFalse(RemoteAppSecurity.isSessionId(""))

        val id = RemoteAppSecurity.newSessionId()
        assertFalse(RemoteAppSecurity.isSessionId("$id.${RemoteAppSecurity.sign(id)}"))
    }

    @Test
    fun theSignatureOfAnAddress_makesNoSessionId() {
        // every client is handed signed addresses: none of them, with its signature, is an id the host made
        for (address in listOf("home", "product?pr-id=3", "sid:home", "addr:home")) {
            val signature = RemoteAppSecurity.sign(address)
            assertTrue(RemoteAppSecurity.verify(address, signature))
            assertFalse(RemoteAppSecurity.isSessionId("$address.$signature"), address)
        }

        // nor is the signature of a session id that of an address
        val id = RemoteAppSecurity.newSessionId()
        assertFalse(RemoteAppSecurity.verify(id.substringBefore('.'), id.substringAfter('.')))
    }

    @Test
    fun theKeyGiven_hasAtLeast32Bytes_andEveryHostGivenItSignsTheSame() {
        val idOfTheKeyInUse = RemoteAppSecurity.newSessionId()
        assertFailsWith<IllegalArgumentException> { RemoteAppSecurity.useKey(ByteArray(31) { 1 }) }
        assertTrue(RemoteAppSecurity.isSessionId(idOfTheKeyInUse), "a key that is refused replaces none")

        val secret = ByteArray(32) { it.toByte() }
        RemoteAppSecurity.useKey(secret)
        try {
            // what another instance, given the same secret, computes: HMAC-SHA256 of the address, in its domain, in Base62
            val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
            val expected = Base62.encodeToString(mac.doFinal("addr:home?pr-id=1".toByteArray()))
            assertEquals(expected, RemoteAppSecurity.sign("home?pr-id=1"))
            assertFalse(RemoteAppSecurity.isSessionId(idOfTheKeyInUse), "an id of the key before is no longer this host's")
            assertTrue(RemoteAppSecurity.isSessionId(RemoteAppSecurity.newSessionId()))
        } finally {
            // a key of its own again, as a host that was given none
            RemoteAppSecurity.useKey(ByteArray(32).also(SecureRandom()::nextBytes))
        }
    }
}
