package br.com.wdc.store.domain.config

import br.com.wdc.framework.commons.log.Log
import java.nio.file.Files
import java.nio.file.Path

class AppConfig private constructor(
    private val properties: Map<String, String>,
) {

    fun get(key: String): String? = properties[key]

    fun get(key: String, defaultValue: String): String = properties[key] ?: defaultValue

    fun getInt(key: String, defaultValue: Int): Int {
        val value = properties[key] ?: return defaultValue
        return try {
            value.toInt()
        } catch (_: NumberFormatException) {
            LOG.warn("Invalid integer value for key '{}': '{}'", key, value)
            defaultValue
        }
    }

    fun getBoolean(key: String, defaultValue: Boolean): Boolean {
        val value = properties[key] ?: return defaultValue
        return value.equals("true", ignoreCase = true)
    }

    /**
     * A list of strings: `["a", "b"]` on one line, or `a, b` without the brackets; each item may be in double or single
     * quotes. Empty when the key is missing.
     */
    fun getList(key: String): List<String> = parseList(properties[key])

    fun withOverride(key: String, value: String): AppConfig {
        val copy = LinkedHashMap(properties)
        copy[key] = value
        return AppConfig(copy)
    }

    companion object {
        private val LOG = Log.getLogger("AppConfig")

        /**
         * Reads the given configuration file; if it does not exist, everything takes its default. One that exists but
         * cannot be read fails: its keys would silently take their defaults — a cluster's instance would start alone,
         * with a key of its own.
         */
        fun load(configFile: Path): AppConfig {
            if (Files.exists(configFile)) {
                LOG.info("Loading configuration from {}", configFile.toAbsolutePath())
                try {
                    return AppConfig(parseToml(Files.readString(configFile)))
                } catch (e: java.io.IOException) {
                    throw java.io.UncheckedIOException("The configuration file $configFile cannot be read", e)
                }
            } else {
                LOG.info("No config file found at {}, using defaults", configFile.toAbsolutePath())
            }
            return AppConfig(emptyMap())
        }

        /** A configuration without a file: everything at its default. */
        fun empty(): AppConfig = AppConfig(emptyMap())

        internal fun parseList(value: String?): List<String> {
            val text = value?.trim() ?: return emptyList()
            val inside = if (text.startsWith("[") && text.endsWith("]")) text.substring(1, text.length - 1) else text
            return inside.split(",").map { unquoted(it.trim()) }.filter { it.isNotEmpty() }
        }

        private fun unquoted(item: String): String =
            if (item.length >= 2 && (item[0] == '"' || item[0] == '\'') && item.last() == item[0]) {
                item.substring(1, item.length - 1)
            } else {
                item
            }

        internal fun parseToml(content: String): Map<String, String> {
            val result = LinkedHashMap<String, String>()
            var currentSection = ""

            // a byte order mark, which some editors put at the start of a file, is not part of the first line: with
            // it there, a first line "[security]" would not read as a section, and its keys would lose their prefix
            for (rawLine in content.removePrefix("\uFEFF").split("\n")) {
                val line = rawLine.trim()

                if (line.isEmpty() || line.startsWith("#")) continue

                if (line.startsWith("[") && line.endsWith("]")) {
                    currentSection = line.substring(1, line.length - 1).trim()
                    continue
                }

                val eqIdx = line.indexOf('=')
                if (eqIdx <= 0) continue

                val key = line.substring(0, eqIdx).trim()
                var value = line.substring(eqIdx + 1).trim()

                if (value.length >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                    value = value.substring(1, value.length - 1)
                }

                val fullKey = if (currentSection.isEmpty()) key else "$currentSection.$key"
                result[fullKey] = value
            }

            return result
        }
    }
}
