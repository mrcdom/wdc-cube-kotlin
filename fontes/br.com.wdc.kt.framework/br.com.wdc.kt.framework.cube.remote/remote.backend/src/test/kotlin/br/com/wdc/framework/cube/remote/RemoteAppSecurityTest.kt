package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.codec.Base62
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The host's session ids: signed, and never written to a log whole. */
class RemoteAppSecurityTest {

    private val security = RemoteAppSecurity(RemoteAppSecurity.newKey())

    @Test
    fun aSessionId_isSigned_andALogShowsOnlyTheStartOfIt() {
        val id = security.newSessionId()
        assertTrue(security.isSessionId(id))

        val logged = RemoteAppSecurity.logName(id)
        assertEquals(id.take(8) + "…", logged)
        assertFalse(security.isSessionId(logged), "what a log shows does not open the session")
    }

    @Test
    fun aRoute_isTheIdsPartBeforeTheDot_andOpensNothingWithoutTheSignature() {
        val id = security.newSessionId()
        val route = RemoteAppSecurity.routeOf(id)
        assertEquals(id.substringBefore('.'), route)
        assertFalse(security.isSessionId(route!!), "a route alone is no session id")
        assertEquals(id, security.sessionIdOfRoute(route), "the host signs the route again for a lookup")

        assertEquals(null, RemoteAppSecurity.routeOf("no-dot"))
        assertEquals(null, RemoteAppSecurity.routeOf("a.b.c"))
        assertEquals(null, RemoteAppSecurity.routeOf(".sig"))
        assertEquals(null, RemoteAppSecurity.routeOf("not/base62.sig"))
        assertFalse(RemoteAppSecurity.isRoute("x".repeat(65)), "longer than any route")
        assertEquals(null, security.sessionIdOfRoute("../x"))
    }

    @Test
    fun anIdWithNoRandomPart_orWithAPartTooMany_isNoSessionId_evenWithTheHostsSignature() {
        assertFalse(security.isSessionId("." + security.signAddress("")))
        assertFalse(security.isSessionId(""))

        val id = security.newSessionId()
        assertFalse(security.isSessionId("$id.${security.signAddress(id)}"))
    }

    @Test
    fun theSignatureOfAnAddress_makesNoSessionId() {
        // every client is handed signed addresses: none of them, with its signature, is an id the host made
        for (address in listOf("home", "product?pr-id=3", "session-id\nhome", "address\nhome")) {
            val signature = security.signAddress(address)
            assertTrue(security.verifyAddress(address, signature))
            assertFalse(security.isSessionId("$address.$signature"), address)
        }

        // nor is the signature of a session id that of an address
        val id = security.newSessionId()
        assertFalse(security.verifyAddress(id.substringBefore('.'), id.substringAfter('.')))
    }

    @Test
    fun aKey_hasAtLeast32Bytes_andEveryHostGivenTheSameSignsTheSame() {
        assertFailsWith<IllegalArgumentException> { RemoteAppSecurity(ByteArray(31) { 1 }) }

        val secret = ByteArray(32) { it.toByte() }
        val one = RemoteAppSecurity(secret)
        val other = RemoteAppSecurity(secret.copyOf())
        // what another instance given the same secret computes: HMAC-SHA256 of
        // "address\n" and the address, its first 16 bytes, in Base62
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
        val expected = Base62.encodeToString(mac.doFinal("address\nhome?pr-id=1".toByteArray()).copyOf(16))
        assertEquals(expected, one.signAddress("home?pr-id=1"))
        assertTrue(other.isSessionId(one.newSessionId()), "the same key: an id of one is the other's")
    }

    @Test
    fun twoHostsInOneProcess_signEachWithItsOwnKey() {
        val one = RemoteAppSecurity(RemoteAppSecurity.newKey())
        val other = RemoteAppSecurity(RemoteAppSecurity.newKey())

        val id = one.newSessionId()
        assertTrue(one.isSessionId(id))
        assertFalse(other.isSessionId(id), "a session id opens only the host that made it")
        assertFalse(other.verifyAddress("home", one.signAddress("home")), "nor does an address it signed")
    }

    @Test
    fun theKeyGiven_isCopied_soChangingTheArrayAfterChangesNothing() {
        val secret = ByteArray(32) { 7 }
        val security = RemoteAppSecurity(secret)
        val id = security.newSessionId()
        secret.fill(0)
        assertTrue(security.isSessionId(id))
    }
}
