package br.com.wdc.store.api.client

/**
 * The headers of an answer written one per line, `name: value` (how the browser's `fetch` gives them to the JS and
 * Wasm transports). A value cannot hold a line break, so the lines split them apart.
 */
internal fun headersOfLines(lines: String): Map<String, String> = buildMap {
    for (line in lines.split('\n')) {
        val colon = line.indexOf(':')
        if (colon > 0) put(line.substring(0, colon).trim(), line.substring(colon + 1).trim())
    }
}
