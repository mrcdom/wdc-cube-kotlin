package br.com.wdc.framework.domain.config

import br.com.wdc.framework.commons.log.Log
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * A host's configuration: the keys of a TOML file, each under its section (`[security]` and `jwt.secret` read as
 * `security.jwt.secret`), as text, with the reads of a number, a boolean and a list. A work directory loads it from
 * `config/application.toml` ([WorkDir.load]).
 *
 * After loading the main file, `application.local.toml` in the same directory is loaded if present and its keys
 * override the main config. Use this file for secrets (passwords, tokens) that must not be committed to version
 * control — add it to `.gitignore`.
 */
class AppConfig private constructor(
    private val properties: Map<String, String>,
    /** The absolute path of the loaded configuration file. */
    val configFilePath: Path,
) {

    /** The directory containing the configuration file. */
    val configFileDir: Path get() = configFilePath.parent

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
        return AppConfig(copy, configFilePath)
    }

    companion object {
        private val LOG = Log.getLogger("AppConfig")

        /** Name of the optional, version-control-ignored override file loaded alongside the main config. */
        private const val LOCAL_OVERRIDE_FILE = "application.local.toml"

        /**
         * Loads the configuration from a TOML file, then the `application.local.toml` next to it, if present. One that
         * is not there fails: a backend started without it would run on defaults nobody chose — a cluster's instance
         * alone, with a key of its own. One that exists but cannot be read fails too, for the same reason.
         *
         * @param configFile the configuration file; it must exist
         */
        fun load(configFile: Path): AppConfig {
            val configPath = configFile.toAbsolutePath().normalize()
            check(Files.exists(configPath)) { "Configuration file not found: $configPath" }
            LOG.info("Loading configuration from {}", configPath)
            try {
                val props = LinkedHashMap(parseToml(Files.readString(configPath)))

                // Load optional local override file (not tracked by version control)
                val localPath = configPath.resolveSibling(LOCAL_OVERRIDE_FILE)
                if (Files.exists(localPath)) {
                    LOG.info("Loading local overrides from {}", localPath)
                    props.putAll(parseToml(Files.readString(localPath)))
                }

                return AppConfig(props, configPath)
            } catch (e: IOException) {
                throw IllegalStateException("Failed to read config file: $configPath", e)
            }
        }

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
