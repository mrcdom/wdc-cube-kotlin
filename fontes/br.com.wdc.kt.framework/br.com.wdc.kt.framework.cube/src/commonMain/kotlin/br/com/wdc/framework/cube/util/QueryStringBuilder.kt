package br.com.wdc.framework.cube.util

/**
 * Writes parameters as a query string (`a=1&b=x%20y`), each name and value percent-encoded from its UTF-8 bytes, all
 * but the unreserved characters of RFC 3986 (letters, digits, `-`, `.`, `_`, `~`) — what [QueryStringParser] reads back
 * the same. A list, any other iterable or an array (a primitive one too) repeats the name, once per element; a `null` is left out, and an empty value is written
 * (`a=`), so that it reads back empty, not absent.
 */
class QueryStringBuilder {

    private val sb = StringBuilder()

    fun append(parameters: Map<String, Any?>) {
        for ((key, value) in parameters) {
            if (value == null) continue
            val elements = elementsOf(value)
            if (elements == null) {
                appendPair(key, value.toString())
            } else {
                elements.forEach { element -> element?.let { appendPair(key, it.toString()) } }
            }
        }
    }

    private fun appendPair(name: String, value: String) {
        if (sb.isNotEmpty()) {
            sb.append('&')
        }
        sb.append(urlEncode(name))
        sb.append('=')
        sb.append(urlEncode(value))
    }

    override fun toString(): String = sb.toString()

    companion object {
        private fun urlEncode(input: String): String {
            val result = StringBuilder(input.length * 2)
            for (byte in input.encodeToByteArray()) {
                val c = byte.toInt() and 0xFF
                when {
                    c in 'A'.code..'Z'.code || c in 'a'.code..'z'.code ||
                    c in '0'.code..'9'.code || c == '-'.code || c == '_'.code ||
                    c == '.'.code || c == '~'.code -> result.append(c.toChar())
                    else -> {
                        result.append('%')
                        result.append(HEX_CHARS[c shr 4])
                        result.append(HEX_CHARS[c and 0x0F])
                    }
                }
            }
            return result.toString()
        }

        private val HEX_CHARS = "0123456789ABCDEF".toCharArray()
    }
}
