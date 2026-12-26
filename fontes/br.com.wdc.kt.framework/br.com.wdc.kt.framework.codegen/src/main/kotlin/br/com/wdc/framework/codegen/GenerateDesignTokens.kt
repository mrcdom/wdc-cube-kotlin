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
 * Groups are the top-level keys of the file; a token is an object with `$value`, its `$type` its own or its group's.
 * Colors are `#RRGGBB` or `#RRGGBBAA`; dimensions whole pixels (`<n>px`); font weights numbers; font families lists of
 * names.
 *
 * **Modes.** A mode (`dark`, `compact`) is a file beside the tokens, `tokens.<mode>.json`, with only the tokens it
 * changes, each of the base and of its type. The CSS writes, after `:root`, one rule per mode under the selector the
 * configuration gives (`[data-theme="dark"]`, `[data-density="compact"]`); the other targets hold the base.
 *
 * ```
 * val config = GenerateDesignTokens.Config(base)
 *     .withSource(Path.of("petshop.design/tokens.json"))
 *     .withPrefix("petshop")
 *     .withObjectName("PetShopTokens")
 *     .withCss(Path.of("petshop.backend/src/main/resources/landing/tokens.css"))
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

    /** One token: its group, its name, its type and its value. */
    class Token(val group: String, val name: String, val type: String, val value: JsonElement) {
        /** `color-primary-light`. */
        val kebab: String get() = "${kebab(group)}-${kebab(name)}"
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

    private fun read(file: Path): Map<String, List<Token>> {
        val root = JsonParser.parseString(file.readText()).asJsonObject
        return root.entrySet().filter { !it.key.startsWith("$") }.associate { (groupName, element) ->
            val group = element.asJsonObject
            val groupType = group.get("\$type")?.asString
            groupName to group.entrySet().filter { !it.key.startsWith("$") }.map { (name, tokenElement) ->
                val token = tokenElement as? JsonObject ?: error("$groupName.$name is no token")
                val type = token.get("\$type")?.asString ?: groupType ?: error("A token without a type: $groupName.$name")
                Token(groupName, name, type, token.get("\$value") ?: error("A token without a value: $groupName.$name")).also(::checkValue)
            }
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

    private fun family(value: JsonElement): List<String> = value.asJsonArray.map { it.asString }

    private fun cssFamily(names: List<String>): String =
        names.joinToString(", ") { if (it.contains('-') && it.endsWith("serif")) it else "'$it'" }

    private fun pascal(name: String): String = name.replaceFirstChar { it.uppercase() }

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
            appendLine("    object ${pascal(entry.key)} {")
            for (token in entry.value) {
                val declaration = when (token.type) {
                    "color" -> "const val ${pascal(token.name)}: Long = ${argb(token.value.asString)}"
                    "dimension" -> "const val ${pascal(token.name)}: Int = ${px(token.value)}"
                    "fontWeight" -> "const val ${pascal(token.name)}: Int = ${token.value.asInt}"
                    else -> "val ${pascal(token.name)}: List<String> = listOf(${family(token.value).joinToString(", ") { "\"$it\"" }})"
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
            appendLine("  $group: {")
            for (token in tokens) {
                val value = when (token.type) {
                    "color" -> "'${cssColor(token.value.asString)}'"
                    "dimension" -> "${px(token.value)}"
                    "fontWeight" -> "${token.value.asInt}"
                    else -> "\"${cssFamily(family(token.value))}\""
                }
                appendLine("    ${token.name}: $value,")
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
