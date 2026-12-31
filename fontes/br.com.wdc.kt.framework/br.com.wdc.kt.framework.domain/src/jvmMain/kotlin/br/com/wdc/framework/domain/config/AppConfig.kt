package br.com.wdc.framework.domain.config

import br.com.wdc.framework.commons.log.Log
import java.nio.file.Files
import java.nio.file.Path

/**
 * A host's configuration: the keys of a TOML file, each under its section (`[security]` and `jwt.secret` read as
 * `security.jwt.secret`), as text, with the reads of a number, a boolean and a list. A work directory loads it from
 * `config/application.toml` ([WorkDir.load]).
 */
class AppConfig private constructor(
    private val properties: Map<String, String>,
    /** The file it was read from ([load]), which an override keeps; `null` for one made in the code ([empty]). */
    val file: Path?,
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
        return AppConfig(copy, file)
    }

    companion object {
        private val LOG = Log.getLogger("AppConfig")

        /**
         * Reads the given configuration file. One that is not there fails: a backend started without it would run on
         * defaults nobody chose — a cluster's instance alone, with a key of its own. One that exists but cannot be
         * read fails too, for the same reason.
         */
        fun load(configFile: Path): AppConfig {
            val path = configFile.toAbsolutePath().normalize()
            check(Files.exists(path)) { "Configuration file not found: $path" }
            LOG.info("Loading configuration from {}", path)
            try {
                return AppConfig(parseToml(Files.readString(path)), path)
            } catch (e: java.io.IOException) {
                throw java.io.UncheckedIOException("The configuration file $path cannot be read", e)
            }
        }

        /** A configuration without a file: everything at its default. */
        fun empty(): AppConfig = AppConfig(emptyMap(), null)

        internal fun parseList(value: String?): List<String> {
            val text = value?.trim() ?: return emptyList()
            val inside = if (text.startsWith("[") && text.endsWith("]")) text.substring(1, text.length - 1) else text
            return inside.split(",").map { unquoted(it.trim()).trim() }.filter { it.isNotEmpty() }
        }

        /** [value] without the double or single quotes around it, when it has a pair of them. */
        private fun unquoted(value: String): String =
            if (value.length >= 2 && (value[0] == '"' || value[0] == '\'') && value.last() == value[0]) {
                value.substring(1, value.length - 1)
            } else {
                value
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
                val value = unquoted(line.substring(eqIdx + 1).trim())

                val fullKey = if (currentSection.isEmpty()) key else "$currentSection.$key"
                result[fullKey] = value
            }

            return result
        }
    }
}
