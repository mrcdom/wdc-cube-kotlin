package br.com.wdc.store.scripts.codegen

import com.google.gson.JsonParser
import java.nio.file.Files
import java.nio.file.Path

/**
 * Writes the WDC Store's UI texts, from the files of `catalog/<language>` in `:store-i18n`, as:
 *
 * - `StoreMessages.kt`, in `:store-i18n`: the languages ([Language]), each language's catalog, the keys
 *   (`MessageKeys`) and one typed accessor per key on `Messages`, with a parameter per placeholder;
 * - `StoreMessageFactories.kt`, in `:store-presentation`: one factory of `Message` per key on `Message.Companion`,
 *   with a parameter per placeholder (`Message.errorSigninTooManySeconds(seconds)`): what the presenters use, so a
 *   missing or misspelled argument does not compile;
 * - `messages.ts`, in the TypeScript remote client: the same, for TypeScript.
 *
 * A language is a folder: `en-US`, the default, and the others. Its files are flat objects, key → text, merged into one
 * catalog: `common.json`, the texts every technology shows, and
 * `kotlin.json`, those only the Kotlin views show; a key in two files of a language is refused. A placeholder is
 * `{name}` or `{name,type}`, the type one of [TYPES]; the accessors and the factories take a parameter of its type
 * (`Number`, `LocalDate`, `Instant`, a message). Every language must have the same keys, and each key the same
 * placeholders with the same types ([check]), and two keys can't make the same Kotlin name. The results are versioned: run `./gradlew :store-scripts:generateMessages` after changing a
 * catalog, and commit what changes. `MessagesCatalogTest` fails while they are out of sync.
 */
object GenerateMessages {

    const val DEFAULT = "en-US"

    /** The types a placeholder may declare: none (a text), a number, a date, a date-time, a message of its own. */
    val TYPES = setOf("", "number", "date", "datetime", "message")

    // the type is whatever follows the comma, so one written wrong (`{at,dateTime}`, `{max, number}`, `{x,}`) is refused
    private val PLACEHOLDER = Regex("\\{([A-Za-z][A-Za-z0-9]*)(,[^{}]*)?\\}")

    /** A key: dotted camelCase words (`cart.title`, `error.home.loadFailed`). */
    private val KEY = Regex("[a-z][A-Za-z0-9]*(\\.[a-z][A-Za-z0-9]*)*")

    private const val HEADER = "Generated from br.com.wdc.kt.store.i18n/catalog/<language>/*.json by ./gradlew :store-scripts:generateMessages: do not edit."

    @JvmStatic
    fun main(args: Array<String>) {
        val storeDir = Path.of(args.firstOrNull() ?: error("Give the store's folder (fontes/br.com.wdc.kt.store)"))
        for (output in generate(storeDir)) {
            Files.createDirectories(output.path.parent)
            Files.writeString(output.path, output.text)
            println("Messages: wrote ${storeDir.relativize(output.path)}")
        }
    }

    /** The catalogs, by language tag, the default first; each sorted by key. */
    fun catalogs(storeDir: Path): Map<String, Map<String, String>> = read(storeDir.resolve("br.com.wdc.kt.store.i18n/catalog"))

    /** The catalogs of a folder with one folder per language, each language's files merged; a key in two is refused. */
    fun read(catalogDir: Path): Map<String, Map<String, String>> {
        val languages = Files.list(catalogDir).use { list -> list.filter(Files::isDirectory).toList() }
        val byTag = languages.associate { dir ->
            val files = Files.list(dir).use { list -> list.filter { it.fileName.toString().endsWith(".json") }.sorted().toList() }
            val catalog = sortedMapOf<String, String>()
            val origin = HashMap<String, String>()
            for (file in files) {
                val json = JsonParser.parseString(Files.readString(file)).asJsonObject
                for ((key, value) in json.entrySet()) {
                    val name = "${dir.fileName}/${file.fileName}"
                    origin.put(key, name)?.let { first -> throw IllegalArgumentException("$key is in both $first and $name") }
                    catalog[key] = value.asString
                }
            }
            dir.fileName.toString() to catalog
        }
        require(DEFAULT in byTag) { "catalog/$DEFAULT is missing" }
        return linkedMapOf<String, Map<String, String>>(DEFAULT to byTag.getValue(DEFAULT)) + byTag.filterKeys { it != DEFAULT }.toSortedMap()
    }

    /** What is wrong with the catalogs: a key missing or extra in a language, with other placeholders, or of a type not known. */
    fun check(catalogs: Map<String, Map<String, String>>): List<String> {
        val reference = catalogs.getValue(DEFAULT)
        val problems = ArrayList<String>()
        for ((tag, catalog) in catalogs) {
            for ((key, text) in catalog) {
                val typeOf = HashMap<String, String>()
                for (match in PLACEHOLDER.findAll(text)) {
                    val type = match.groupValues[2].removePrefix(",")
                    if (match.groups[2] != null && type !in TYPES - "") problems += "$tag: $key has ${match.value}, a type not known"
                    // one name, one type: the accessor takes one parameter for it
                    val before = typeOf.put(match.groupValues[1], type)
                    if (before != null && before != type) {
                        problems += "$tag: $key has {${match.groupValues[1]}} as ${before.ifEmpty { "a text" }} and as ${type.ifEmpty { "a text" }}"
                    }
                }
            }
            if (tag == DEFAULT) continue
            (reference.keys - catalog.keys).forEach { problems += "$tag: missing $it" }
            (catalog.keys - reference.keys).forEach { problems += "$tag: $it is not in $DEFAULT" }
            for ((key, text) in catalog) {
                val expected = reference[key]?.let(::placeholders) ?: continue
                if (placeholders(text) != expected) problems += "$tag: $key has ${placeholders(text)}, $DEFAULT has $expected"
            }
        }
        // a key is dotted camelCase words: each word is a part of the accessor's name
        reference.keys.filterNot { KEY.matches(it) }.forEach { problems += "$it is not dotted camelCase words" }
        // `a.bC` and `aB.c` would make the same accessor
        reference.keys.groupBy(::accessor).filterValues { it.size > 1 }.forEach { (name, keys) ->
            problems += "${keys.joinToString(" and ")} both make $name"
        }
        return problems
    }

    fun generate(storeDir: Path): List<GenerateDesignTokens.Output> {
        val catalogs = catalogs(storeDir)
        val problems = check(catalogs)
        require(problems.isEmpty()) { "The catalogs disagree:\n" + problems.joinToString("\n") }
        return listOf(
            GenerateDesignTokens.Output(
                storeDir.resolve("br.com.wdc.kt.store.i18n/src/commonMain/kotlin/br/com/wdc/store/i18n/StoreMessages.kt"),
                kotlin(catalogs),
            ),
            GenerateDesignTokens.Output(
                storeDir.resolve("br.com.wdc.kt.store.presentation/src/commonMain/kotlin/br/com/wdc/store/presentation/i18n/StoreMessageFactories.kt"),
                kotlinFactories(catalogs),
            ),
            GenerateDesignTokens.Output(
                storeDir.resolve("br.com.wdc.kt.store.view.remote/remote.views/remote.react.typescript/src/scripts/messages.ts"),
                typescript(catalogs),
            ),
        )
    }

    /** The placeholders of [text], name → type (`""` for a text), in the order they first show. */
    fun placeholders(text: String): Map<String, String> =
        PLACEHOLDER.findAll(text).associate { it.groupValues[1] to it.groupValues[2].removePrefix(",") }

    /** The type of a parameter for a placeholder, in the accessors of `Messages`. */
    private fun accessorType(type: String): String = when (type) {
        "number" -> "Number"
        "date" -> "LocalDate"
        "datetime" -> "Instant"
        "message" -> "CatalogMessage"
        else -> "Any?"
    }

    /** The type of a parameter for a placeholder, in the factories of `Message`, and how it becomes an argument. */
    private fun factoryParameter(name: String, type: String): Pair<String, String> = when (type) {
        "number" -> "Number" to "MessageArgs.number($name)"
        "date" -> "LocalDate" to "MessageArgs.date($name)"
        "datetime" -> "Instant" to "MessageArgs.dateTime($name)"
        "message" -> "Message" to name
        // a message given for a text travels nested; anything else as its text
        else -> "Any" to "($name as? Message ?: $name.toString())"
    }

    private fun imports(reference: Map<String, String>, types: Map<String, String>): List<String> {
        val used = reference.values.flatMap { placeholders(it).values }.toSet()
        return types.filterKeys { it in used }.values.sorted()
    }

    /** `cart.purchaseNumber` → `cartPurchaseNumber`. */
    private fun accessor(key: String): String =
        key.split('.').mapIndexed { i, part -> if (i == 0) part else part.replaceFirstChar { it.uppercase() } }.joinToString("")

    /** `en-US` → `EnUs`. */
    private fun enumName(tag: String): String =
        tag.split('-', '_').joinToString("") { it.lowercase().replaceFirstChar { c -> c.uppercase() } }

    private fun kotlinString(text: String): String =
        "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\$", "\\\$").replace("\n", "\\n") + "\""

    private fun tsString(text: String): String =
        "'" + text.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n") + "'"

    // :: Kotlin

    private fun kotlin(catalogs: Map<String, Map<String, String>>): String = buildString {
        val reference = catalogs.getValue(DEFAULT)
        appendLine("// $HEADER")
        appendLine("package br.com.wdc.store.i18n")
        appendLine()
        val kotlinImports = imports(reference, mapOf("date" to "kotlinx.datetime.LocalDate", "datetime" to "kotlin.time.Instant"))
        for (import in kotlinImports) appendLine("import $import")
        if (kotlinImports.isNotEmpty()) appendLine()
        appendLine("/** The languages of the catalogs. [Default] is ${DEFAULT}. */")
        appendLine("enum class Language(val tag: String) {")
        for (tag in catalogs.keys) appendLine("    ${enumName(tag)}(\"$tag\"),")
        appendLine("    ;")
        appendLine()
        appendLine("    companion object {")
        appendLine("        val Default: Language = ${enumName(DEFAULT)}")
        appendLine()
        appendLine("        /** The language of a platform's tag (`pt-BR`, `pt_BR`, `pt`): the same tag, else the same language, else [Default]. */")
        appendLine("        fun of(tag: String?): Language {")
        appendLine("            val wanted = tag?.replace('_', '-')?.lowercase() ?: return Default")
        appendLine("            return entries.firstOrNull { it.tag.lowercase() == wanted }")
        appendLine("                ?: entries.firstOrNull { it.tag.substringBefore('-').lowercase() == wanted.substringBefore('-') }")
        appendLine("                ?: Default")
        appendLine("        }")
        appendLine("    }")
        appendLine("}")
        appendLine()
        appendLine("/** The keys of the catalogs. */")
        appendLine("object MessageKeys {")
        for (key in reference.keys) appendLine("    const val ${accessor(key).replaceFirstChar { it.uppercase() }} = \"$key\"")
        appendLine("}")
        for (key in reference.keys) {
            val params = placeholders(reference.getValue(key))
            appendLine()
            appendLine("/** ${reference.getValue(key).replace("*/", "* /")} */")
            val signature = params.entries.joinToString(", ") { (name, type) -> "$name: ${accessorType(type)}" }
            val args = params.keys.joinToString(", ") { "\"$it\" to $it" }
            val call = if (params.isEmpty()) "text(MessageKeys.${accessor(key).replaceFirstChar { it.uppercase() }})"
            else "text(MessageKeys.${accessor(key).replaceFirstChar { it.uppercase() }}, $args)"
            appendLine("fun Messages.${accessor(key)}($signature): String = $call")
        }
        appendLine()
        appendLine("internal fun catalogOf(language: Language): Map<String, String> = when (language) {")
        for (tag in catalogs.keys) appendLine("    Language.${enumName(tag)} -> ${enumName(tag)}Catalog")
        appendLine("}")
        for ((tag, catalog) in catalogs) {
            appendLine()
            appendLine("private val ${enumName(tag)}Catalog: Map<String, String> = mapOf(")
            for ((key, text) in catalog) appendLine("    \"$key\" to ${kotlinString(text)},")
            appendLine(")")
        }
    }

    private fun kotlinFactories(catalogs: Map<String, Map<String, String>>): String = buildString {
        val reference = catalogs.getValue(DEFAULT)
        appendLine("// $HEADER")
        appendLine("package br.com.wdc.store.presentation.i18n")
        appendLine()
        val factoryImports = listOf("br.com.wdc.store.i18n.MessageKeys") + imports(
            reference,
            mapOf("number" to "br.com.wdc.store.i18n.MessageArgs", "date" to "br.com.wdc.store.i18n.MessageArgs", "datetime" to "br.com.wdc.store.i18n.MessageArgs"),
        ).distinct() + imports(reference, mapOf("date" to "kotlinx.datetime.LocalDate", "datetime" to "kotlin.time.Instant"))
        for (import in factoryImports.sorted()) appendLine("import $import")
        for (key in reference.keys) {
            val params = placeholders(reference.getValue(key)).map { (name, type) -> name to factoryParameter(name, type) }
            val constant = "MessageKeys.${accessor(key).replaceFirstChar { it.uppercase() }}"
            appendLine()
            appendLine("/** ${reference.getValue(key).replace("*/", "* /")} */")
            val signature = params.joinToString(", ") { (name, typed) -> "$name: ${typed.first}" }
            val call = if (params.isEmpty()) "Message($constant)"
            else "Message($constant, mapOf(${params.joinToString(", ") { (name, typed) -> "\"$name\" to ${typed.second}" }}))"
            appendLine("fun Message.Companion.${accessor(key)}($signature): Message = $call")
        }
    }

    // :: TypeScript

    private fun typescript(catalogs: Map<String, Map<String, String>>): String = buildString {
        val reference = catalogs.getValue(DEFAULT)
        appendLine("// $HEADER")
        appendLine()
        appendLine("/** The languages of the catalogs; the first is the default. */")
        appendLine("export const LANGUAGES = [${catalogs.keys.joinToString(", ") { "'$it'" }}] as const")
        appendLine("export type Language = (typeof LANGUAGES)[number]")
        appendLine("export const DEFAULT_LANGUAGE: Language = '$DEFAULT'")
        appendLine()
        appendLine("export type MessageKey =")
        for (key in reference.keys) appendLine("  | '$key'")
        appendLine()
        appendLine("const CATALOGS: Record<Language, Record<MessageKey, string>> = {")
        for ((tag, catalog) in catalogs) {
            appendLine("  '$tag': {")
            for ((key, text) in catalog) appendLine("    '$key': ${tsString(text)},")
            appendLine("  },")
        }
        appendLine("}")
        appendLine()
        appendLine("/** The language of a browser's tag (`pt-BR`, `pt`): the same tag, else the same language, else the default. */")
        appendLine("export function languageOf(tag: string | null | undefined): Language {")
        appendLine("  if (!tag) return DEFAULT_LANGUAGE")
        appendLine("  const wanted = tag.replace('_', '-').toLowerCase()")
        appendLine("  return (")
        appendLine("    LANGUAGES.find((it) => it.toLowerCase() === wanted) ??")
        appendLine("    LANGUAGES.find((it) => it.split('-')[0].toLowerCase() === wanted.split('-')[0]) ??")
        appendLine("    DEFAULT_LANGUAGE")
        appendLine("  )")
        appendLine("}")
        appendLine()
        appendLine("/** A text to show, as it travels from the presentation: a key of the catalog and the values of its placeholders. */")
        appendLine("export interface CatalogMessage {")
        appendLine("  key: string")
        appendLine("  args?: Record<string, MessageArg>")
        appendLine("}")
        appendLine()
        appendLine("/** The value of a placeholder: a number, a date and a date-time travel as text; a message as a message. */")
        appendLine("export type MessageArg = string | number | CatalogMessage | null | undefined")
        appendLine()
        appendLine("const PLACEHOLDER = /\\{([A-Za-z][A-Za-z0-9]*)(?:,([a-z]+))?\\}/g")
        appendLine()
        appendLine("/**")
        appendLine(" * The UI texts in one language: each key's text, each placeholder replaced by its argument, formatted by the type it")
        appendLine(" * declares: `{name}` as it is, `{name,number}` a plain decimal with the language's separators, `{name,date}` an ISO")
        appendLine(" * date with `format.date`, `{name,datetime}` an ISO instant with `format.dateTime` in the browser's time zone,")
        appendLine(" * `{name,message}` a message of its own in the same language. A value that does not read as its type shows as it")
        appendLine(" * is; a placeholder without an argument stays as it is; an argument given as `null` shows as nothing.")
        appendLine(" */")
        appendLine("export class Messages {")
        appendLine("  constructor(readonly language: Language) {}")
        appendLine()
        appendLine("  private raw(key: string): string {")
        appendLine("    return (CATALOGS[this.language] as Record<string, string>)[key] ?? (CATALOGS[DEFAULT_LANGUAGE] as Record<string, string>)[key] ?? key")
        appendLine("  }")
        appendLine()
        appendLine("  text(key: MessageKey | string, args: Record<string, MessageArg> = {}): string {")
        appendLine("    return this.raw(key).replace(PLACEHOLDER, (whole, name: string, type: string | undefined) =>")
        appendLine("      name in args ? this.argument(type, args[name]) : whole,")
        appendLine("    )")
        appendLine("  }")
        appendLine()
        appendLine("  /** The text of a presenter's message, its nested messages alike; empty for none. */")
        appendLine("  translate(message: CatalogMessage | null | undefined): string {")
        appendLine("    return message && typeof message.key === 'string' && message.key ? this.text(message.key, message.args ?? {}) : ''")
        appendLine("  }")
        appendLine()
        appendLine("  /** A civil date with this language's `format.date`. */")
        appendLine("  date(year: number, month: number, day: number): string {")
        appendLine("    return this.pattern(this.raw('format.date'), year, month, day, 0, 0, 0)")
        appendLine("  }")
        appendLine()
        appendLine("  /** A plain decimal (`-1234.5`) with this language's separators (`-1,234.5`, `-1.234,5`); anything else as it is. */")
        appendLine("  numberText(value: string): string {")
        appendLine("    const match = /^(-?)(\\d+)(?:\\.(\\d+))?\$/.exec(value)")
        appendLine("    if (!match) return value")
        appendLine("    const whole = match[2].replace(/\\B(?=(\\d{3})+\$)/g, this.raw('format.groupSeparator'))")
        appendLine("    const fraction = match[3] === undefined ? '' : this.raw('format.decimalSeparator') + match[3]")
        appendLine("    return match[1] + whole + fraction")
        appendLine("  }")
        appendLine()
        appendLine("  /** An ISO date (`2026-12-18`) with this language's `format.date`; anything else as it is. */")
        appendLine("  dateText(value: string): string {")
        appendLine("    const match = /^(\\d{4})-(\\d{2})-(\\d{2})\$/.exec(value)")
        appendLine("    if (!match) return value")
        appendLine("    const [year, month, day] = [Number(match[1]), Number(match[2]), Number(match[3])]")
        appendLine("    const date = new Date(2000, month - 1, day)")
        appendLine("    date.setFullYear(year)")
        appendLine("    if (date.getFullYear() !== year || date.getMonth() !== month - 1 || date.getDate() !== day) return value")
        appendLine("    return this.pattern(this.raw('format.date'), year, month, day, 0, 0, 0)")
        appendLine("  }")
        appendLine()
        appendLine("  /** An ISO instant (`2026-12-18T13:40:00Z`, or with an offset) with this language's `format.dateTime`, in the browser's time zone; anything else as it is. */")
        appendLine("  dateTimeText(value: string): string {")
        appendLine("    if (!/^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}(?::\\d{2}(?:\\.\\d+)?)?(?:Z|[+-]\\d{2}:\\d{2})\$/.test(value)) return value")
        appendLine("    const date = new Date(value)")
        appendLine("    if (isNaN(date.getTime())) return value")
        appendLine("    return this.pattern(this.raw('format.dateTime'), date.getFullYear(), date.getMonth() + 1, date.getDate(), date.getHours(), date.getMinutes(), date.getSeconds())")
        appendLine("  }")
        appendLine()
        appendLine("  private argument(type: string | undefined, value: MessageArg): string {")
        appendLine("    if (value === null || value === undefined) return ''")
        appendLine("    if (typeof value === 'object') return this.translate(value)")
        appendLine("    const plain = typeof value === 'number' ? plainNumber(value) : String(value)")
        appendLine("    switch (type) {")
        appendLine("      case 'number':")
        appendLine("        return this.numberText(plain)")
        appendLine("      case 'date':")
        appendLine("        return this.dateText(plain)")
        appendLine("      case 'datetime':")
        appendLine("        return this.dateTimeText(plain)")
        appendLine("      default:")
        appendLine("        return plain")
        appendLine("    }")
        appendLine("  }")
        appendLine()
        appendLine("  /** `yyyy`/`yy` year, `MM`/`M` month, `dd`/`d` day, `HH`/`H` hour, `hh`/`h` 12-hour clock, `mm`/`m` minute, `ss`/`s` second, `a` AM/PM. */")
        appendLine("  private pattern(format: string, year: number, month: number, day: number, hour: number, minute: number, second: number): string {")
        appendLine("    return format.replace(/(.)\\1*/g, (run) => {")
        appendLine("      const pad = (value: number) => String(value).padStart(run.length, '0')")
        appendLine("      switch (run[0]) {")
        appendLine("        case 'y':")
        appendLine("          return run.length === 2 ? pad(year % 100) : pad(year)")
        appendLine("        case 'M':")
        appendLine("          return pad(month)")
        appendLine("        case 'd':")
        appendLine("          return pad(day)")
        appendLine("        case 'H':")
        appendLine("          return pad(hour)")
        appendLine("        case 'h':")
        appendLine("          return pad(hour % 12 === 0 ? 12 : hour % 12)")
        appendLine("        case 'm':")
        appendLine("          return pad(minute)")
        appendLine("        case 's':")
        appendLine("          return pad(second)")
        appendLine("        case 'a':")
        appendLine("          return hour < 12 ? 'AM' : 'PM'")
        appendLine("        default:")
        appendLine("          return run")
        appendLine("      }")
        appendLine("    })")
        appendLine("  }")
        appendLine("}")
        appendLine()
        appendLine("/**")
        appendLine(" * A number as a plain decimal, without exponent or trailing zeros (`12345678.5`, `0.0001`), as `MessageArgs.number`")
        appendLine(" * writes it: the digits of its shortest text, its exponent moved into the point.")
        appendLine(" */")
        appendLine("function plainNumber(value: number): string {")
        appendLine("  const text = String(value)")
        appendLine("  if (!Number.isFinite(value)) return text")
        appendLine("  const e = text.search(/e/i)")
        appendLine("  const exponent = e < 0 ? 0 : Number(text.substring(e + 1))")
        appendLine("  const negative = text.startsWith('-')")
        appendLine("  const mantissa = (e < 0 ? text : text.substring(0, e)).replace('-', '')")
        appendLine("  const dot = mantissa.indexOf('.')")
        appendLine("  const digits = mantissa.replace('.', '')")
        appendLine("  const point = (dot < 0 ? mantissa.length : dot) + exponent")
        appendLine("  let whole: string")
        appendLine("  let fraction: string")
        appendLine("  if (point <= 0) {")
        appendLine("    whole = '0'")
        appendLine("    fraction = '0'.repeat(-point) + digits")
        appendLine("  } else if (point >= digits.length) {")
        appendLine("    whole = digits + '0'.repeat(point - digits.length)")
        appendLine("    fraction = ''")
        appendLine("  } else {")
        appendLine("    whole = digits.substring(0, point)")
        appendLine("    fraction = digits.substring(point)")
        appendLine("  }")
        appendLine("  const w = whole.replace(/^0+/, '') || '0'")
        appendLine("  const f = fraction.replace(/0+\$/, '')")
        appendLine("  const out = f ? `\${w}.\${f}` : w")
        appendLine("  return negative && out !== '0' ? `-\${out}` : out")
        appendLine("}")
    }
}
