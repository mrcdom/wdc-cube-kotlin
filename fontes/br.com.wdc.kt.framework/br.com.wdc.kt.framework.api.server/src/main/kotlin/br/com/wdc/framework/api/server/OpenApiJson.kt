package br.com.wdc.framework.api.server

/**
 * A JSON tree — maps, lists, texts, numbers and booleans — written as indented text, two spaces a level: the form the
 * OpenAPI document is committed in, so a change to it reads line by line in a diff. A key whose value is `null` is
 * left out. A text is escaped as JSON requires and no more: `<`, `&` and `'` go as they are.
 */
internal object OpenApiJson {

    fun write(value: Any?): String = StringBuilder().also { write(it, value, 0) }.toString()

    private fun write(out: StringBuilder, value: Any?, depth: Int) {
        when (value) {
            null -> out.append("null")
            is String -> quote(out, value)
            is Boolean -> out.append(value)
            is Number -> out.append(value.toString())
            is Map<*, *> -> {
                val entries = value.entries.filter { it.value != null }
                if (entries.isEmpty()) {
                    out.append("{}")
                    return
                }
                out.append('{')
                entries.forEachIndexed { i, (key, item) ->
                    if (i > 0) out.append(',')
                    newLine(out, depth + 1)
                    quote(out, key as? String ?: throw IllegalArgumentException("A JSON key is a text: $key"))
                    out.append(": ")
                    write(out, item, depth + 1)
                }
                newLine(out, depth)
                out.append('}')
            }
            is Collection<*> -> {
                if (value.isEmpty()) {
                    out.append("[]")
                    return
                }
                out.append('[')
                value.forEachIndexed { i, item ->
                    if (i > 0) out.append(',')
                    newLine(out, depth + 1)
                    write(out, item, depth + 1)
                }
                newLine(out, depth)
                out.append(']')
            }
            else -> throw IllegalArgumentException("Not a JSON value: ${value::class.java.name}")
        }
    }

    private fun newLine(out: StringBuilder, depth: Int) {
        out.append('\n')
        repeat(depth) { out.append("  ") }
    }

    private fun quote(out: StringBuilder, text: String) {
        out.append('"')
        for (c in text) {
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                ' ', ' ' -> out.append(String.format("\\u%04x", c.code))
                else -> if (c < ' ') out.append(String.format("\\u%04x", c.code)) else out.append(c)
            }
        }
        out.append('"')
    }
}
