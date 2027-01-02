package br.com.wdc.framework.codegen

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.nameWithoutExtension
import kotlin.io.path.readText
import kotlin.math.roundToInt

/**
 * Generates the design tokens' code for every view technology from a `tokens.json` (W3C Design Tokens format): the
 * palette, the spacing, the radii and the type.
 *
 * It writes, each target optional: a Kotlin object, in one or more packages, which every Kotlin view reads (Compose,
 * the native views, a Kotlin/JS client); a TypeScript constant; and CSS custom properties, in `:root`.
 *
 * Groups are the top-level keys of the file, and may hold groups, whose names join the token's (`brand.900`); a token
 * is an object with `$value`, its `$type` its own or the nearest group's. Two tokens never share a name in any output.
 * Colors are `#RRGGBB` or `#RRGGBBAA`; dimensions whole pixels (`<n>px`); font weights numbers; font families lists of
 * names.
 *
 * **Modes.** A mode (`dark`, `compact`) is a file beside the tokens, `tokens.<mode>.json`, with only the tokens it
 * changes, each of the base and of its type. The CSS writes, after `:root`, one rule per mode under the selector the
 * configuration gives (`[data-theme="dark"]`, `[data-density="compact"]`); the other targets hold the base.
 *
 * ```
 * val config = GenerateDesignTokens.Config(base)
 *     .withSource(Path.of("library.design/tokens.json"))
 *     .withPrefix("library")
 *     .withObjectName("LibraryTokens")
 *     .withCss(Path.of("library.backend/src/main/resources/landing/tokens.css"))
 *     .withMode("dark", "[data-theme=\"dark\"]")
 * GenerateDesignTokens.render(config).write()
 * ```
 */
object GenerateDesignTokens {

    /** What the generator reads and where it writes, each path from [base]. */
    class Config(base: Path) {
        val base: Path = base.toAbsolutePath().normalize()
        var source: Path? = null; private set
        private var sourceLabel: String? = null
        var command: String = "GenerateDesignTokens"; private set
        var prefix: String = "app"; private set
        var objectName: String = "Tokens"; private set
        var title: String = "The design tokens"; private set
        internal val kotlin = LinkedHashMap<Path, String>()
        internal val typeScript = ArrayList<Path>()
        internal val css = ArrayList<Path>()
        private val modes = LinkedHashMap<String, String>()

        /** The tokens: a W3C Design Tokens file. */
        fun withSource(source: Path) = apply { this.source = source }

        /** How the generated files' notice names the tokens; without it, their path. */
        fun withSourceLabel(label: String) = apply { sourceLabel = label }

        val label: String get() = sourceLabel ?: source.toString().replace('\\', '/')

        /** How to run the generator again, as the notice and the problems name it (`./gradlew :app-scripts:generateDesignTokens`). */
        fun withCommand(command: String) = apply { this.command = command }

        /** The prefix of the CSS custom properties (`--<prefix>-color-primary`). */
        fun withPrefix(prefix: String) = apply { this.prefix = prefix }

        /** The name of the Kotlin object and of the TypeScript constant. */
        fun withObjectName(name: String) = apply { objectName = name }

        /** How the code's doc starts: "The design tokens". */
        fun withTitle(title: String) = apply { this.title = title }

        /** A Kotlin object: its folder and its package. */
        fun withKotlin(folder: Path, kotlinPackage: String) = apply { kotlin[folder] = kotlinPackage }

        /** A TypeScript file. */
        fun withTypeScript(file: Path) = apply { typeScript.add(file) }

        /** A CSS file. */
        fun withCss(file: Path) = apply { css.add(file) }

        /** A mode of the CSS: `tokens.<name>.json` beside the tokens, written under [selector]. */
        fun withMode(name: String, selector: String) = apply { modes[name] = selector }

        val modesBySelector: Map<String, String> get() = modes
    }

    /**
     * One token: its group (the outermost), its name inside it, its type and its value. A token of a group inside that
     * one has the path to it in its name: `brand.900`.
     */
    class Token(val group: String, val name: String, val type: String, val value: JsonElement) {
        /** `color-primary-light`, `color-brand-900`. */
        val kebab: String get() = "${kebab(group)}-${kebab(name.replace('.', '-'))}"

        /** Its name as a member of its group: `primaryLight`, `brand900`. */
        val member: String get() = camel(name)

        /** Its name in Kotlin, where none starts with a digit: `Brand900`, and `Space4` for `space.4`. */
        internal val constant: String get() = pascal(member).let { if (it.first().isDigit()) objectOf(group) + it else it }
    }

    /** Every file of the configured targets, by its path from the configuration's base. */
    fun render(config: Config): GeneratedFiles {
        val source = config.base.resolve(checkNotNull(config.source) { "The design tokens need their source" })
        val groups = read(source)
        // Every mode is read, and refused when wrong, whatever the outputs; only the CSS writes them.
        val modes = config.modesBySelector.map { (mode, selector) -> selector to modeTokens(source, mode, groups) }
        val notice = "Generated from ${config.label} by ${config.command}: do not edit."
        val out = LinkedHashMap<Path, String>()
        for ((folder, pkg) in config.kotlin) out[folder.resolve("${config.objectName}.kt")] = kotlin(config, notice, pkg, groups)
        for (file in config.typeScript) out[file] = typeScript(config, notice, groups)
        if (config.css.isNotEmpty()) {
            val css = css(config, notice, groups, modes)
            for (file in config.css) out[file] = css
        }
        return GeneratedFiles(config.command, config.base, out)
    }

    // :: Reading

    /** The tokens by their outermost group; a group inside another one adds its name to its tokens'. */
    private fun read(file: Path): Map<String, List<Token>> {
        val root = JsonParser.parseString(file.readText()).asJsonObject
        val rootType = root.get("\$type")?.asString
        val groups = root.entrySet().filter { !it.key.startsWith("$") }.associate { (groupName, element) ->
            val group = element as? JsonObject ?: error("$groupName is no group of tokens")
            check(!group.has("\$value")) { "A token outside a group: $groupName" }
            val tokens = ArrayList<Token>()
            flatten(groupName, "", group, rootType, tokens)
            groupName to tokens
        }
        requireNames(groups)
        return groups
    }

    /** Each output can write every name, and two tokens never share one: the last would win in silence, or not compile. */
    private fun requireNames(groups: Map<String, List<Token>>) {
        fun distinct(tokens: List<Token>, nameOf: (Token) -> String) {
            for ((name, same) in tokens.groupBy(nameOf)) {
                check(same.size == 1) { "Tokens with one name, $name: ${same.map { "${it.group}.${it.name}" }}" }
            }
        }
        for ((name, same) in groups.keys.groupBy(::objectOf)) check(same.size == 1) { "Groups with one name, $name: $same" }
        for ((group, tokens) in groups) {
            check(group.first().isLetter() && NAME.matches(group) && '.' !in group) {
                "A group's name is a letter, then letters, digits and single hyphens: $group"
            }
            check(objectOf(group) !in KOTLIN_TYPES) { "A group named $group would hide a type its tokens have in Kotlin" }
            for (token in tokens) {
                check(NAME.matches(token.name)) { "A token's name has letters, digits and single hyphens: $group.${token.name}" }
            }
            distinct(tokens) { it.member }
            distinct(tokens) { it.constant }
        }
        distinct(groups.values.flatten()) { it.kebab }
    }

    /** The types of the tokens in the Kotlin object, where a group is an object too. */
    private val KOTLIN_TYPES = setOf("Int", "Long", "List")
    private val IDENTIFIER = Regex("[A-Za-z][A-Za-z0-9]*")
    private val NAME = Regex("[A-Za-z0-9]+([.-][A-Za-z0-9]+)*")
    private val NUMBER = Regex("0|[1-9][0-9]*")

    /** Adds to [out] the tokens of [node], the group at [path] inside [group], and of the groups inside it. */
    private fun flatten(group: String, path: String, node: JsonObject, inheritedType: String?, out: MutableList<Token>) {
        val groupType = node.get("\$type")?.asString ?: inheritedType
        for ((key, element) in node.entrySet()) {
            if (key.startsWith("$")) continue
            val name = path + key
            val child = element as? JsonObject ?: error("$group.$name is no token")
            val value = child.get("\$value")
            if (value == null) {
                check(child.entrySet().any { !it.key.startsWith("$") }) { "A token without a value: $group.$name" }
                flatten(group, "$name.", child, groupType, out)
                continue
            }
            val type = child.get("\$type")?.asString ?: groupType ?: error("A token without a type: $group.$name")
            out += Token(group, name, type, value).also(::checkValue)
        }
    }

    /** The tokens of a mode, in the base's order, each refused unless the base has it with the same type. */
    private fun modeTokens(source: Path, mode: String, base: Map<String, List<Token>>): List<Token> {
        val file = source.resolveSibling("${source.nameWithoutExtension}.$mode.json")
        check(file.isRegularFile()) { "The mode $mode has no file: $file" }
        val changed = read(file).values.flatten().associateBy { it.kebab }.toMutableMap()
        val out = ArrayList<Token>()
        for (token in base.values.flatten()) {
            val mine = changed.remove(token.kebab) ?: continue
            check(mine.type == token.type) { "The mode $mode makes ${token.kebab} a ${mine.type}; the base has it a ${token.type}" }
            out += mine
        }
        check(changed.isEmpty()) { "The mode $mode has tokens the base has not: ${changed.keys}" }
        return out
    }

    private fun checkValue(token: Token) {
        when (token.type) {
            "color" -> rgba(token.value.asString)
            "dimension" -> px(token.value)
            "fontWeight" -> token.value.asInt
            "fontFamily" -> family(token.value)
            else -> error("Unknown token type ${token.type}: ${token.group}.${token.name}")
        }
    }

    // :: Values

    /** `#RRGGBB` or `#RRGGBBAA` as red, green, blue, alpha (0–255). */
    private fun rgba(hex: String): IntArray {
        require(Regex("#[0-9A-Fa-f]{6}([0-9A-Fa-f]{2})?").matches(hex)) { "Not a #RRGGBB(AA) color: $hex" }
        val channel = { i: Int -> hex.substring(1 + 2 * i, 3 + 2 * i).toInt(16) }
        return intArrayOf(channel(0), channel(1), channel(2), if (hex.length == 9) channel(3) else 255)
    }

    private fun argb(hex: String): String {
        val (r, g, b, a) = rgba(hex).toList()
        return "0x%02X%02X%02X%02XL".format(a, r, g, b)
    }

    private fun cssColor(hex: String): String {
        val (r, g, b, a) = rgba(hex).toList()
        if (a == 255) return "#%02X%02X%02X".format(r, g, b)
        val alpha = (a / 255.0 * 100).roundToInt() / 100.0
        return "rgba($r, $g, $b, ${alpha.toString().trimEnd('0').trimEnd('.')})"
    }

    private fun px(value: JsonElement): Int {
        val text = value.asString
        require(Regex("\\d+px").matches(text)) { "A dimension is whole pixels: $text" }
        return text.removeSuffix("px").toInt()
    }

    private fun family(value: JsonElement): List<String> = value.asJsonArray.map { it.asString }.onEach {
        require(it.isNotBlank() && it.none { c -> c == '"' || c == '\\' }) { "Not the name of a font: $it" }
    }

    /** The names as CSS lists them: a keyword (`system-ui`, `sans-serif`) is none once quoted, so only what needs it is. */
    private fun cssFamily(names: List<String>): String =
        names.joinToString(", ") { if (CSS_IDENTIFIER.matches(it)) it else "\"$it\"" }

    private val CSS_IDENTIFIER = Regex("-?[A-Za-z_][A-Za-z0-9_-]*")

    private fun pascal(name: String): String = name.replaceFirstChar { it.uppercase() }

    /** `brand.900` and `bath-grooming` as one name: `brand900`, `bathGrooming`. */
    private fun camel(name: String): String = name.split('.', '-').reduce { path, next -> path + pascal(next) }

    /** A group's object in Kotlin. */
    private fun objectOf(group: String): String = pascal(camel(group))

    private fun kebab(name: String): String = name.replace(Regex("([a-z0-9])([A-Z])"), "$1-$2").lowercase()

    private fun cssValue(token: Token): String = when (token.type) {
        "color" -> cssColor(token.value.asString)
        "dimension" -> "${px(token.value)}px"
        "fontWeight" -> "${token.value.asInt}"
        else -> cssFamily(family(token.value))
    }

    // :: Kotlin

    private fun kotlin(config: Config, notice: String, pkg: String, groups: Map<String, List<Token>>): String = buildString {
        appendLine("// $notice")
        appendLine("package $pkg")
        appendLine()
        appendLine("/**")
        appendLine(" * ${config.title}, the same for every view technology. Colors are `0xAARRGGBB`; dimensions are in the")
        appendLine(" * platform's unit (dp, pt, px); font weights are CSS weights.")
        appendLine(" */")
        appendLine("object ${config.objectName} {")
        for ((index, entry) in groups.entries.withIndex()) {
            if (index > 0) appendLine()
            appendLine("    object ${objectOf(entry.key)} {")
            for (token in entry.value) {
                val name = token.constant
                val declaration = when (token.type) {
                    "color" -> "const val $name: Long = ${argb(token.value.asString)}"
                    "dimension" -> "const val $name: Int = ${px(token.value)}"
                    "fontWeight" -> "const val $name: Int = ${token.value.asInt}"
                    else -> "val $name: List<String> = listOf(${family(token.value).joinToString(", ") { "\"$it\"" }})"
                }
                appendLine("        $declaration")
            }
            appendLine("    }")
        }
        appendLine("}")
    }

    // :: TypeScript

    private fun typeScript(config: Config, notice: String, groups: Map<String, List<Token>>): String = buildString {
        appendLine("// $notice")
        appendLine()
        appendLine("/** ${config.title}, the same for every view technology. Dimensions in px. */")
        appendLine("export const ${config.objectName} = {")
        for ((group, tokens) in groups) {
            appendLine("  ${camel(group)}: {")
            for (token in tokens) {
                val value = when (token.type) {
                    "color" -> "'${cssColor(token.value.asString)}'"
                    "dimension" -> "${px(token.value)}"
                    "fontWeight" -> "${token.value.asInt}"
                    else -> "'${cssFamily(family(token.value)).replace("'", "\\'")}'"
                }
                // `2xl` is no name of TypeScript: a key that is neither a name nor a number goes as text
                val key = token.member.let { if (IDENTIFIER.matches(it) || NUMBER.matches(it)) it else "'$it'" }
                appendLine("    $key: $value,")
            }
            appendLine("  },")
        }
        appendLine("} as const")
    }

    // :: CSS

    private fun css(config: Config, notice: String, groups: Map<String, List<Token>>, modes: List<Pair<String, List<Token>>>): String = buildString {
        appendLine("/* $notice */")
        appendLine(":root {")
        for (token in groups.values.flatten()) appendLine("  --${config.prefix}-${token.kebab}: ${cssValue(token)};")
        appendLine("}")
        for ((selector, tokens) in modes) {
            appendLine()
            appendLine("$selector {")
            for (token in tokens) appendLine("  --${config.prefix}-${token.kebab}: ${cssValue(token)};")
            appendLine("}")
        }
    }
}
