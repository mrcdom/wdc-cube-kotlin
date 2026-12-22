package br.com.wdc.framework.cube.util

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.CubeIntent

/**
 * Reads a query string into the parameters of a [CubeIntent]: `+` is a space, `%XX` sequences are UTF-8 bytes, a name
 * repeated makes a list, and a name without `=` is ignored — what [QueryStringBuilder] writes, read back the
 * same.
 */
object QueryStringParser {

    private val logger = Log.getLogger("QueryStringParser")

    fun parse(url: CubeIntent, data: String?) {
        if (!data.isNullOrBlank()) {
            try {
                parseParameters(url, data)
            } catch (exn: Exception) {
                logger.warn("Parsing URL: {}", exn.message)
            }
        }
    }

    /** The value of a hex digit, or -1 when [c] is not one. */
    private fun convertHexDigit(c: Byte): Int = when (c.toInt().toChar()) {
        in '0'..'9' -> c - '0'.code.toByte()
        in 'a'..'f' -> c - 'a'.code.toByte() + 10
        in 'A'..'F' -> c - 'A'.code.toByte() + 10
        else -> -1
    }

    private fun putMapEntry(url: CubeIntent, name: String, value: String) {
        val oldValue = url.getParameterValue(name)

        if (oldValue == null) {
            url.setParameter(name, value)
        } else if (oldValue is List<*>) {
            @Suppress("UNCHECKED_CAST")
            val list = oldValue as MutableList<String>
            list.add(value)
        } else {
            // oldValue is a single String — promote to list
            val list = mutableListOf(oldValue.toString(), value)
            url.setParameter(name, list)
        }
    }

    /**
     * Reads `name=value` pairs joined by `&` into [url]'s parameters, as the Java framework does: on the UTF-8 bytes of
     * [data], `+` is a space and `%` with two hex digits is a byte; a `%` not followed by two hex digits, as in an
     * address typed by hand or cut short, stands for itself. Each name and value is read as UTF-8 once decoded.
     */
    fun parseParameters(url: CubeIntent, data: String) {
        if (data.isEmpty()) return

        val bytes = data.encodeToByteArray()
        val out = ByteArray(bytes.size)
        var ox = 0
        var key: String? = null
        var ix = 0

        while (ix < bytes.size) {
            val c = bytes[ix++]
            when (c.toInt().toChar()) {
                '&' -> {
                    if (key != null) {
                        putMapEntry(url, key, out.decodeToString(0, ox))
                        key = null
                    }
                    ox = 0
                }
                '=' -> {
                    if (key == null) {
                        key = out.decodeToString(0, ox)
                        ox = 0
                    } else {
                        out[ox++] = c
                    }
                }
                '+' -> out[ox++] = ' '.code.toByte()
                '%' -> {
                    val encoded = ix + 1 < bytes.size && convertHexDigit(bytes[ix]) >= 0 &&
                        convertHexDigit(bytes[ix + 1]) >= 0
                    out[ox++] = if (encoded) {
                        ((convertHexDigit(bytes[ix++]) shl 4) or convertHexDigit(bytes[ix++])).toByte()
                    } else {
                        c
                    }
                }
                else -> out[ox++] = c
            }
        }

        // The last value does not end in '&'. So save it now.
        if (key != null) {
            putMapEntry(url, key, out.decodeToString(0, ox))
        }
    }
}
