package br.com.wdc.framework.commons.net

import java.net.InetAddress

/**
 * The proxies in front of the server whose `X-Real-IP` is believed: each one an address (`10.0.0.5`, `::1`) or a range
 * in CIDR (`172.30.0.0/24`, `fd00::/8`). A proxy overwrites `X-Real-IP` with the address that connected to it, so the
 * header names the client only on a connection that comes from the proxy. From anyone else it is whatever the client
 * sent, and the connection's own address is the client's. Without proxies, the header is never believed.
 *
 * Only literal addresses: a host name is refused, since resolving it would ask the DNS and its answer may change. An
 * IPv4 address is four decimal octets; an IPv6 one has a `:` and no zone (`fe80::1%eth0` is refused). Nothing here
 * ever asks the DNS.
 *
 * @throws IllegalArgumentException for an entry that is not an address or a range
 */
class TrustedProxies(entries: Collection<String>) {

    private class Range(val network: ByteArray, val bits: Int) {
        fun contains(address: ByteArray): Boolean {
            if (address.size != network.size) return false
            val whole = bits / 8
            for (i in 0 until whole) if (address[i] != network[i]) return false
            val rest = bits % 8
            if (rest == 0) return true
            val mask = (0xFF shl (8 - rest)) and 0xFF
            return (address[whole].toInt() and mask) == (network[whole].toInt() and mask)
        }
    }

    private val ranges: List<Range> = entries.map { it.trim() }.filter { it.isNotEmpty() }.map(::rangeOf)

    /** Whether no proxy is trusted: then the header is never believed. */
    val isEmpty: Boolean get() = ranges.isEmpty()

    /** Whether [address], a literal address, is one of the proxies. */
    fun contains(address: String?): Boolean {
        if (address == null || ranges.isEmpty()) return false
        val bytes = literalOrNull(address) ?: return false
        return ranges.any { it.contains(bytes) }
    }

    /**
     * The client's address: [realIp] (the `X-Real-IP` header) when [peer], the address that connected, is a proxy and
     * the header holds a literal address; [peer] otherwise. Either comes without the brackets of an IPv6 address
     * (`[::1]` is `::1`), so the same client has the same address whatever transport it came by.
     */
    fun clientAddress(peer: String?, realIp: String?): String? {
        val bare = peer?.trim()?.let(::unbracketed)
        val told = realIp?.trim()?.let(::unbracketed)?.takeIf { literalOrNull(it) != null }
        return if (told != null && contains(bare)) told else bare
    }

    companion object {
        /** No proxy: the connection's address is always the client's. */
        val NONE = TrustedProxies(emptyList())

        private fun rangeOf(entry: String): Range {
            val slash = entry.indexOf('/')
            val host = if (slash < 0) entry else entry.substring(0, slash)
            val network = requireNotNull(literalOrNull(host)) { "Not an address or a CIDR range: '$entry'" }
            val max = network.size * 8
            val bits = if (slash < 0) {
                max
            } else {
                // only 1 to 3 ASCII digits: no sign, no other script's digit
                val prefix = entry.substring(slash + 1)
                val digits = prefix.takeIf { it.length in 1..3 && it.all { c -> c in '0'..'9' } }
                requireNotNull(digits?.toInt()?.takeIf { it in 0..max }) {
                    "Not an address or a CIDR range: '$entry'"
                }
            }
            return Range(network, bits)
        }

        private fun unbracketed(text: String): String =
            if (text.length > 2 && text.startsWith('[') && text.endsWith(']')) text.substring(1, text.length - 1) else text

        /**
         * The bytes of a literal IPv4 or IPv6 address, or `null` for anything else (a host name included). An IPv4
         * address is parsed here, octet by octet. Only text with a `:` goes to [InetAddress], and only ASCII hex digits,
         * `:` and `.`, starting with a hex digit or a `:`: [InetAddress] reads such text as an IPv6 literal, and refuses
         * it if it is none, without asking the DNS. Any other start (a `.`, a digit of another script) it would look up
         * as a host name.
         */
        private fun literalOrNull(text: String): ByteArray? {
            val bare = unbracketed(text)
            if (bare.isEmpty()) return null
            if (':' !in bare) return ipv4OrNull(bare)
            if (!isHexDigit(bare[0]) && bare[0] != ':') return null
            if (!bare.all { isHexDigit(it) || it == ':' || it == '.' }) return null
            return try {
                InetAddress.getByName(bare).address
            } catch (_: Exception) {
                null
            }
        }

        private fun isHexDigit(c: Char): Boolean = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

        private fun ipv4OrNull(text: String): ByteArray? {
            val parts = text.split('.')
            if (parts.size != 4) return null
            val bytes = ByteArray(4)
            for ((i, part) in parts.withIndex()) {
                if (part.isEmpty() || part.length > 3 || !part.all { it in '0'..'9' }) return null
                val value = part.toInt()
                if (value > 255) return null
                bytes[i] = value.toByte()
            }
            return bytes
        }
    }
}
