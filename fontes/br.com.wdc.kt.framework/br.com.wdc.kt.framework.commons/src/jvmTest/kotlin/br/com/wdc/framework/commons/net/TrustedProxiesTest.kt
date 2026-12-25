package br.com.wdc.framework.commons.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TrustedProxiesTest {

    @Test
    fun theHeaderIsBelievedOnlyFromAProxy() {
        val proxies = TrustedProxies(listOf("10.0.0.5"))
        assertEquals("198.51.100.7", proxies.clientAddress(peer = "10.0.0.5", realIp = "198.51.100.7"))
        assertEquals("203.0.113.9", proxies.clientAddress(peer = "203.0.113.9", realIp = "198.51.100.7"), "a client that talks to the server directly")
        assertEquals("10.0.0.5", proxies.clientAddress(peer = "10.0.0.5", realIp = " "), "a proxy that tells nothing")
        assertEquals("10.0.0.5", proxies.clientAddress(peer = "10.0.0.5", realIp = null))
    }

    @Test
    fun withoutProxies_theHeaderIsNeverBelieved() {
        assertEquals("127.0.0.1", TrustedProxies.NONE.clientAddress(peer = "127.0.0.1", realIp = "198.51.100.7"))
        assertTrue(TrustedProxies(listOf(" ", "")).isEmpty)
    }

    @Test
    fun aRangeHoldsTheAddressesOfItsPrefix() {
        val proxies = TrustedProxies(listOf("172.30.0.0/24", "fd00::/8", "192.168.1.128/25"))
        assertTrue(proxies.contains("172.30.0.1"))
        assertTrue(proxies.contains("172.30.0.255"))
        assertFalse(proxies.contains("172.30.1.0"))
        assertTrue(proxies.contains("192.168.1.200"))
        assertFalse(proxies.contains("192.168.1.127"))
        assertTrue(proxies.contains("fd12:3456::1"))
        assertFalse(proxies.contains("fe80::1"))
        assertFalse(proxies.contains("::ffff:172.31.0.1"))
        assertTrue(proxies.contains("::ffff:172.30.0.9"), "an IPv4 address written as IPv6 is the same address")
        assertTrue(TrustedProxies(listOf("0.0.0.0/0")).contains("8.8.8.8"))
    }

    @Test
    fun aHostNameOrAMalformedEntryIsRefused() {
        for (entry in listOf("nginx", "proxy.example.com", "10.0.0.5/33", "10.0.0/8", "10.0.0.5/x", "fd00::/129", "1.2.3.4.5",
            "cafe.babe.dead.beef", "a.b.c.d", "10.0.0.256", "10.0.0.-1", "fe80::1%eth0",
            // a prefix is 1 to 3 ASCII digits: no sign, no other script's digit, no padding past three
            "10.0.0.0/+8", "10.0.0.0/-0", "10.0.0.0/", "10.0.0.0/0008", "10.0.0.0/\u0668", "10.0.0.0/ 8")) {
            assertFailsWith<IllegalArgumentException>(entry) { TrustedProxies(listOf(entry)) }
        }
        assertFalse(TrustedProxies(listOf("10.0.0.5")).contains("nginx"), "a peer that is no address is no proxy")
    }

    @Test
    fun aHeaderThatIsNoAddress_isNotBelieved() {
        val proxies = TrustedProxies(listOf("10.0.0.5"))
        for (told in listOf("unknown", "198.51.100.7, 10.0.0.1", "cafe.babe.dead.beef", "<script>")) {
            assertEquals("10.0.0.5", proxies.clientAddress(peer = "10.0.0.5", realIp = told), told)
        }
    }

    @Test
    fun whatTheResolverWouldLookUp_isNoAddress() {
        // text InetAddress would not read as a literal, and so would look up as a host name: refused before it
        val proxies = TrustedProxies(listOf("10.0.0.5"))
        for (told in listOf(".:1", "\u0663::1", "::\u0663", "g::1", "[.:1]")) {
            assertEquals("10.0.0.5", proxies.clientAddress("10.0.0.5", told), told)
            assertFailsWith<IllegalArgumentException>(told) { TrustedProxies(listOf(told)) }
        }
    }

    @Test
    fun anIpv6Address_comesWithoutItsBrackets() {
        val proxies = TrustedProxies(listOf("::1"))
        assertEquals("2001:db8::7", proxies.clientAddress(peer = "[::1]", realIp = "[2001:db8::7]"))
        assertEquals("::1", proxies.clientAddress(peer = "[::1]", realIp = null))
        assertEquals("::1", TrustedProxies.NONE.clientAddress(peer = "[::1]", realIp = null))
    }

    @Test
    fun aPrefixOfThreeDigits_isTheNumberTheyWrite() {
        assertTrue(TrustedProxies(listOf("10.0.0.0/008")).contains("10.1.2.3"))
    }

    @Test
    fun aPeerWithSpacesAround_isStillTheProxy() {
        val proxies = TrustedProxies(listOf("10.0.0.0/8"))
        assertEquals("198.51.100.7", proxies.clientAddress(peer = " 10.0.0.5 ", realIp = "198.51.100.7"))
        assertEquals("10.0.0.5", TrustedProxies.NONE.clientAddress(peer = " 10.0.0.5 ", realIp = null))
        assertTrue(proxies.contains("10.0.0.5"))
    }
}
