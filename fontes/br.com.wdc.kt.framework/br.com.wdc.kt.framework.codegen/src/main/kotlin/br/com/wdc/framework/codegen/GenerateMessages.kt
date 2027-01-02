package br.com.wdc.framework.codegen

import com.google.gson.JsonParser
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.streams.toList

/**
 * Generates the UI texts' code for every view technology from a catalog folder: one folder per language (the default,
 * and any other found, such as `pt-BR`), each with JSON files of key → text, merged into one catalog; a key in two
 * files of a language is refused.
 *
 * A placeholder declares the type of its argument: `{name}` a text, `{name,number}` a plain decimal (`1234.5`) shown
 * with the language's separators, `{name,date}` an ISO local date (`2026-12-18`) shown with `format.date`,
 * `{name,datetime}` an ISO instant (`2026-12-18T13:40:00Z`) shown with `format.dateTime` in the local time zone,
 * `{name,message}` a message of its own, shown in the same language. Two choose a text of their own:
 * - `{n, plural, =0 {no books} one {# book} other {# books}}`: a plain decimal; an exact match (`=0`, `=1`) first, then
 *   the CLDR category of the number in the language ([PluralRules]), then `other`; `#` in the branch is the number,
 *   with the language's separators;
 * - `{x, select, novel {a novel} other {a book}}`: a text, such as an enum's name; its branch, else `other`.
 *
 * A branch is a text of its own, with placeholders, another plural or select among them. Every plural and select has
 * `other`; every language of a key declares the same placeholders, those in branches included, with the same types,
 * and its own branches (Portuguese says `=0` where English says `other`). The catalog has the keys the formatting
 * reads ([FORMAT_KEYS]); a key is dotted camelCase words, and two keys can't make the same Kotlin name ([check]).
 *
 * It writes, each target optional:
 * - the Kotlin texts, in their package: `Messages.kt`, the runtime ([`Messages`], `CatalogMessage`, `MessageArgs`,
 *   `MessageCatalog`), and `<Prefix>Messages.kt`, the languages (`Language`: `of(tag)` the exact tag, `match(tag)` the
 *   catalog's language for any tag), each language's texts, its plural rules, the keys (`MessageKeys`) and one typed
 *   accessor per key on `Messages`, with a parameter per placeholder (a plural a `Number`, a select a `String`);
 * - the Kotlin factories, `<Prefix>MessageFactories.kt`: one factory per key on the application's `Message.Companion`,
 *   in its package (`Message(key, args)`), typed like the accessors, so a missing or misspelled argument does not
 *   compile;
 * - the TypeScript texts: the same, with the runtime, in one file, and each language but the default in a file of its
 *   own beside it (`messages.pt-BR.ts`), loaded by `loadLanguage(language)`, which a client awaits before it draws;
 *   the languages are a `const` object and a type of one name (`Language.PT_BR`, whose value is the tag `'pt-BR'`),
 *   with `LANGUAGES` and `DEFAULT_LANGUAGE`.
 *
 * The Kotlin texts keep each language's texts in nested objects of at most [BLOCK_KEYS] keys, in key order, each
 * loaded the first time a key of it is asked, so no generated initializer grows with the catalog (a JVM method holds
 * at most 64 KB of code). A catalog takes at most [MAX_KEYS] keys; a larger application splits its texts into module
 * catalogs ([Config.withModuleOf]), whose Kotlin texts the application's `Messages` finds once each is added to it at
 * start (`Messages.add(<Prefix>Catalog)`), and whose texts the TypeScript carries with the application's
 * ([Config.withModule]).
 *
 * ```
 * val config = GenerateMessages.Config(base)
 *     .withCatalog(Path.of("library.i18n/catalog"))
 *     .withPrefix("Library")
 *     .withKotlin(Path.of("library.i18n/src/commonMain/kotlin/br/com/wdc/library/i18n"), "br.com.wdc.library.i18n")
 *     .withTypeScript(Path.of("library.react/src/messages.ts"))
 * GenerateMessages.render(config).write()
 * ```
 */
object GenerateMessages {

    /** The types a placeholder declares after its name; none is a text. */
    val TYPES = listOf("number", "date", "datetime", "message", "plural", "select")

    /**
     * The most keys a catalog takes: its keys are one object of constants and its accessors one file, and a JVM class
     * holds at most 65,535 constants. A larger application splits its texts into module catalogs
     * ([Config.withModuleOf]).
     */
    const val MAX_KEYS = 10_000

    /** The keys of one block of texts: each language's texts go in objects of at most this many keys. */
    const val BLOCK_KEYS = 256

    /** The keys the formatting reads. */
    val FORMAT_KEYS = listOf("format.groupSeparator", "format.decimalSeparator", "format.date", "format.dateTime")

    private val CATEGORIES = listOf("zero", "one", "two", "few", "many", "other")

    /** A key: dotted camelCase words (`cart.title`, `error.home.loadFailed`). */
    private val KEY = Regex("[a-z][A-Za-z0-9]*(\\.[a-z][A-Za-z0-9]*)*")

    /** A language tag: letters and digits, the first a letter, parts joined by `-` or `_` (`en-US`, `pt-BR`, `pt`). */
    private val TAG = Regex("[A-Za-z][A-Za-z0-9]*([-_][A-Za-z0-9]+)*")

    /** A module's namespace: one camelCase word, the first word of every key of its catalog. */
    private val NAMESPACE = Regex("[a-z][A-Za-z0-9]*")

    /** What the generator reads and where it writes, each path from [base]; every target is optional. */
    class Config(base: Path) {
        val base: Path = base.toAbsolutePath().normalize()
        var catalog: Path? = null; private set
        private var catalogLabel: String? = null
        var defaultLanguage: String = "en-US"; private set
        var prefix: String = "App"; private set
        var command: String = "GenerateMessages"; private set
        var kotlin: Path? = null; private set
        var kotlinPackage: String? = null; private set
        var factories: Path? = null; private set
        var factoriesPackage: String? = null; private set
        val typeScript = ArrayList<Path>()
        var rootPackage: String? = null; private set
        var namespace: String? = null; private set
        val modules = LinkedHashMap<String, Path>()
        internal var blockKeys: Int = BLOCK_KEYS; private set

        /** The catalog: a folder with one folder per language. */
        fun withCatalog(folder: Path) = apply { catalog = folder }

        /** How the generated files' notice names the catalog; without it, its path. */
        fun withCatalogLabel(label: String) = apply { catalogLabel = label }

        val label: String get() = catalogLabel ?: (catalog.toString().replace('\\', '/') + "/<language>/*.json")

        /** The default language, the one every other is checked against: `en-US` unless told another. */
        fun withDefaultLanguage(language: String) = apply { defaultLanguage = language }

        /** The prefix of the generated files' names: `<Prefix>Messages.kt`, `<Prefix>MessageFactories.kt`. */
        fun withPrefix(prefix: String) = apply { this.prefix = prefix }

        /** How to run the generator again, as the notice and the problems name it. */
        fun withCommand(command: String) = apply { this.command = command }

        /** The Kotlin texts and their runtime: their folder and their package. */
        fun withKotlin(folder: Path, kotlinPackage: String) = apply {
            kotlin = folder
            this.kotlinPackage = kotlinPackage
        }

        /** The Kotlin factories of the application's `Message`: their folder and the package of `Message`. */
        fun withKotlinFactories(folder: Path, kotlinPackage: String) = apply {
            factories = folder
            factoriesPackage = kotlinPackage
        }

        /** A TypeScript file, with the runtime; each language but the default goes in a file of its own beside it. */
        fun withTypeScript(file: Path) = apply { typeScript.add(file) }

        /**
         * Makes this the catalog of a module of the application: its keys all start with [namespace] and a dot, its
         * Kotlin texts hold only its keys (`<Prefix>MessageKeys`), their accessors on the application's `Messages`, and
         * their texts, offered to the application's texts, in [rootPackage], by `<Prefix>Catalog`, which the
         * application adds at start (`Messages.add(<Prefix>Catalog)`). The runtime, the languages, the formatting and
         * its keys, and the TypeScript stay the application's catalog's ([withModule]).
         */
        fun withModuleOf(rootPackage: String, namespace: String) = apply {
            this.rootPackage = rootPackage
            this.namespace = namespace
        }

        /**
         * A module's catalog, under [namespace], whose texts the TypeScript carries with the application's: a client
         * sees one catalog.
         */
        fun withModule(namespace: String, catalog: Path) = apply { modules[namespace] = catalog }

        /** Blocks of [keys] keys instead of [BLOCK_KEYS]: a small catalog of the tests then spans several blocks. */
        internal fun withBlockKeys(keys: Int) = apply {
            require(keys > 0) { "A block holds at least one key" }
            blockKeys = keys
        }
    }

    /** Every file of the configured targets, by its path from the configuration's base. */
    fun render(config: Config): GeneratedFiles {
        val catalogs = read(config)
        val namespace = config.namespace
        val problems = problems(catalogs, config.defaultLanguage, formatKeys = namespace == null)
        require(problems.isEmpty()) { "The catalogs disagree:\n" + problems.joinToString("\n") }
        val keys = catalogs.getValue(config.defaultLanguage).keys
        require(keys.size <= MAX_KEYS) {
            "The catalog ${config.label} has ${keys.size} keys, and a catalog takes at most $MAX_KEYS: split its texts " +
                "into module catalogs (Config.withModuleOf)"
        }
        if (namespace != null) {
            checkModule(namespace, keys, config.label)
            require(config.typeScript.isEmpty() && config.modules.isEmpty()) {
                "A module's texts reach the TypeScript through the application's catalog (Config.withModule): ${config.label}"
            }
        }
        val writer = Writer(config, catalogs)
        val out = LinkedHashMap<Path, String>()
        config.kotlin?.let { folder ->
            // a module's texts run in the application's runtime
            if (namespace == null) out[folder.resolve("Messages.kt")] = writer.runtime()
            out[folder.resolve("${config.prefix}Messages.kt")] = writer.kotlin()
        }
        config.factories?.let { folder ->
            check(config.kotlin != null) { "The factories need the Kotlin texts" }
            out[folder.resolve("${config.prefix}MessageFactories.kt")] = writer.factories()
        }
        if (config.typeScript.isNotEmpty()) {
            val whole = withModules(config, catalogs)
            for (file in config.typeScript) out += Writer(config, whole).typeScript(file)
        }
        return GeneratedFiles(config.command, config.base, out)
    }

    /** A module's namespace is one camelCase word, and every key of its catalog starts with it and a dot. */
    private fun checkModule(namespace: String, keys: Collection<String>, label: String) {
        require(NAMESPACE.matches(namespace)) { "A module's namespace is one camelCase word: $namespace" }
        keys.firstOrNull { !it.startsWith("$namespace.") }?.let { key ->
            throw IllegalArgumentException("The key $key of $label is not under its module's namespace, $namespace.")
        }
    }

    /** The application's catalogs with the texts of its modules, each under its namespace, for the TypeScript. */
    private fun withModules(config: Config, catalogs: Map<String, Map<String, String>>): Map<String, Map<String, String>> {
        if (config.modules.isEmpty()) return catalogs
        val whole = catalogs.mapValuesTo(LinkedHashMap()) { (_, texts) -> texts.toSortedMap() }
        val namespaces = namespaces(catalogs.getValue(config.defaultLanguage).keys)
        for ((namespace, folder) in config.modules) {
            val dir = config.base.resolve(folder)
            val texts = read(dir, config.defaultLanguage)
            val problems = problems(texts, config.defaultLanguage, formatKeys = false)
            require(problems.isEmpty()) { "The catalogs of the module $namespace disagree:\n" + problems.joinToString("\n") }
            checkModule(namespace, texts.getValue(config.defaultLanguage).keys, dir.toString())
            require(namespace !in namespaces) { "The namespace $namespace of the module $dir is the application's catalog's too" }
            require(catalogs.keys.containsAll(texts.keys)) {
                "The module $dir has the languages ${texts.keys}, and the application's catalog only ${catalogs.keys}"
            }
            // a language of the application that the module lacks shows the module's keys in the default language
            texts.forEach { (tag, entries) -> whole.getValue(tag).putAll(entries) }
        }
        return whole
    }

    /** The first word of each key. */
    private fun namespaces(keys: Collection<String>): Set<String> = keys.mapTo(sortedSetOf()) { it.substringBefore('.') }

    /** The catalogs of the configuration, by language tag, the default first; each sorted by key. */
    fun read(config: Config): Map<String, Map<String, String>> =
        read(config.base.resolve(checkNotNull(config.catalog) { "The texts need their catalog" }), config.defaultLanguage)

    /** The catalogs of a folder with one folder per language, each language's files merged; a key in two is refused. */
    fun read(catalogDir: Path, defaultLanguage: String = "en-US"): Map<String, Map<String, String>> {
        val languages = Files.list(catalogDir).use { list -> list.filter { it.isDirectory() }.toList() }
        val byTag = languages.associate { dir ->
            val files = Files.list(dir).use { list -> list.filter { it.name.endsWith(".json") }.sorted().toList() }
            val catalog = sortedMapOf<String, String>()
            val origin = HashMap<String, String>()
            for (file in files) {
                val json = JsonParser.parseString(file.readText()).asJsonObject
                for ((key, value) in json.entrySet()) {
                    val name = "${dir.name}/${file.name}"
                    origin.put(key, name)?.let { first -> throw IllegalArgumentException("$key is in both $first and $name") }
                    catalog[key] = value.asString
                }
            }
            dir.name to catalog
        }
        require(defaultLanguage in byTag) { "The catalog of the default language, $defaultLanguage, is missing" }
        return linkedMapOf<String, Map<String, String>>(defaultLanguage to byTag.getValue(defaultLanguage)) +
            byTag.filterKeys { it != defaultLanguage }.toSortedMap()
    }

    /**
     * What is wrong with the catalogs, one line each: a text that does not parse (a brace that does not close, a type
     * not in [TYPES], a plural or a select without `other`...), a key missing or extra in a language or with other
     * placeholders, a format key missing, a language without plural rules, a key that is not dotted camelCase words,
     * two keys that make the same Kotlin name, a tag that is not a language tag, or two tags that make the same
     * constant (`pt-BR` and `pt_BR` both make `PT_BR`).
     */
    fun check(catalogs: Map<String, Map<String, String>>, defaultLanguage: String = "en-US"): List<String> =
        problems(catalogs, defaultLanguage, formatKeys = true)

    /** [check]'s problems; the format keys are asked only of an application's catalog ([formatKeys]), not a module's. */
    private fun problems(catalogs: Map<String, Map<String, String>>, defaultLanguage: String, formatKeys: Boolean): List<String> {
        val reference = catalogs.getValue(defaultLanguage)
        val problems = ArrayList<String>()
        val parsed = catalogs.mapValues { (tag, catalog) ->
            catalog.mapValues { (key, text) ->
                try {
                    placeholders(text)
                } catch (e: IllegalStateException) {
                    problems += "$tag: $key: ${e.message}"
                    null
                }
            }
        }
        // a tag makes the language's constant: letters and digits, the first a letter, parts joined by - or _
        catalogs.keys.filterNot { TAG.matches(it) }.forEach { problems += "$it: not a language tag (en-US, pt-BR, pt)" }
        val constants = catalogs.keys.filter { TAG.matches(it) }.groupBy(::enumName)
        constants.filterValues { it.size > 1 }.forEach { (name, tags) ->
            problems += "${tags.joinToString(" and ")} both make $name"
        }
        for ((tag, catalog) in catalogs) {
            if (!PluralRules.knows(tag)) problems += "$tag: no plural rules for the language: add its CLDR rules to PluralRules"
            if (tag == defaultLanguage) continue
            (reference.keys - catalog.keys).forEach { problems += "$tag: missing $it" }
            (catalog.keys - reference.keys).forEach { problems += "$tag: $it is not in $defaultLanguage" }
            for (key in catalog.keys) {
                val expected = parsed.getValue(defaultLanguage)[key] ?: continue
                val actual = parsed.getValue(tag)[key] ?: continue
                if (actual != expected) problems += "$tag: $key has ${show(actual)}, $defaultLanguage has ${show(expected)}"
            }
        }
        if (formatKeys) FORMAT_KEYS.filter { it !in reference }.forEach { problems += "$defaultLanguage: missing $it, which the formatting reads" }
        // a key is dotted camelCase words: each word is a part of the accessor's name
        reference.keys.filterNot { KEY.matches(it) }.forEach { problems += "$it is not dotted camelCase words" }
        // `a.bC` and `aB.c` would make the same accessor
        reference.keys.groupBy(::accessor).filterValues { it.size > 1 }.forEach { (name, keys) ->
            problems += "${keys.joinToString(" and ")} both make $name"
        }
        return problems
    }

    private fun show(placeholders: Map<String, String>): String =
        placeholders.entries.joinToString(", ", "{", "}") { (name, type) -> if (type.isEmpty()) name else "$name,$type" }

    /**
     * The placeholders of a text, those in the branches of a plural or a select included, in order of first use: name →
     * type (`""` when it declares none). A type not in [TYPES], a name used with two types, a brace that does not close
     * or closes nothing, a plural or a select without `other`, a branch twice, or a plural branch that is neither
     * `=<number>` nor a CLDR category, is refused with an [IllegalStateException].
     */
    fun placeholders(text: String): Map<String, String> {
        val names = LinkedHashMap<String, String>()
        scan(text, 0, text.length, names, text)
        return names
    }

    private fun scan(text: String, from: Int, to: Int, names: MutableMap<String, String>, whole: String) {
        var i = from
        while (i < to) {
            when (text[i]) {
                '}' -> throw IllegalStateException("a } closes no placeholder: $whole")
                '{' -> {
                    val close = closing(text, i, to)
                    check(close >= 0) { "a { that does not close: $whole" }
                    placeholder(text.substring(i + 1, close), names, whole)
                    i = close + 1
                }
                else -> i++
            }
        }
    }

    /** The index of the brace that closes the one at [open], before [to]; -1 when none does. */
    private fun closing(text: String, open: Int, to: Int): Int {
        var depth = 0
        for (i in open until to) {
            when (text[i]) {
                '{' -> depth++
                '}' -> if (--depth == 0) return i
            }
        }
        return -1
    }

    private fun placeholder(inner: String, names: MutableMap<String, String>, whole: String) {
        val comma = inner.indexOf(',')
        val name = (if (comma < 0) inner else inner.substring(0, comma)).trim()
        check(Regex("[A-Za-z][A-Za-z0-9]*").matches(name)) { "the placeholder {$inner} has no name: $whole" }
        if (comma < 0) return record(names, name, "", whole)
        val rest = inner.substring(comma + 1)
        val second = rest.indexOf(',')
        val type = (if (second < 0) rest else rest.substring(0, second)).trim()
        check(type in TYPES) { "the placeholder {$inner} has a type not in $TYPES: $whole" }
        val choice = type == "plural" || type == "select"
        check(choice == second >= 0) {
            if (choice) "the $type {$name} has no branches: $whole" else "the placeholder {$inner} has something after its type: $whole"
        }
        record(names, name, type, whole)
        if (choice) branches(rest.substring(second + 1), type, names, whole)
    }

    private fun record(names: MutableMap<String, String>, name: String, type: String, whole: String) {
        val previous = names.put(name, type)
        check(previous == null || previous == type) {
            "the placeholder {$name} is ${previous!!.ifEmpty { "a text" }} and ${type.ifEmpty { "a text" }}: $whole"
        }
    }

    private fun branches(spec: String, type: String, names: MutableMap<String, String>, whole: String) {
        val selectors = HashSet<String>()
        var i = 0
        while (true) {
            while (i < spec.length && spec[i].isWhitespace()) i++
            if (i >= spec.length) break
            val start = i
            while (i < spec.length && spec[i] != '{' && !spec[i].isWhitespace()) i++
            val selector = spec.substring(start, i)
            while (i < spec.length && spec[i].isWhitespace()) i++
            check(selector.isNotEmpty() && i < spec.length && spec[i] == '{') { "the $type branch $selector has no {text}: $whole" }
            val valid = if (type == "plural") Regex("=\\d+(\\.\\d+)?").matches(selector) || selector in CATEGORIES
            else Regex("[A-Za-z0-9_-]+").matches(selector)
            check(valid) { "the $type branch $selector is not one: $whole" }
            check(selectors.add(selector)) { "the $type branch $selector is there twice: $whole" }
            val close = closing(spec, i, spec.length)
            check(close >= 0) { "a { that does not close: $whole" }
            scan(spec, i + 1, close, names, whole)
            i = close + 1
        }
        check("other" in selectors) { "the $type has no other: $whole" }
    }

    /** `cart.purchaseNumber` → `cartPurchaseNumber`. */
    private fun accessor(key: String): String =
        key.split('.').mapIndexed { i, part -> if (i == 0) part else part.replaceFirstChar { it.uppercase() } }.joinToString("")

    private fun constant(key: String): String = accessor(key).replaceFirstChar { it.uppercase() }

    /** `en-US` → `EN_US`, `pt` → `PT`: the language's constant, in Kotlin and in TypeScript. */
    private fun enumName(tag: String): String = tag.replace('-', '_').uppercase()

    private fun kotlinString(text: String): String =
        "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\$", "\\\$").replace("\n", "\\n") + "\""

    private fun tsString(text: String): String =
        "'" + text.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n") + "'"

    private fun doc(text: String): String = text.replace("*/", "* /")

    private fun template(name: String): String =
        checkNotNull(GenerateMessages::class.java.getResourceAsStream(name)) { "The template $name is missing" }
            .use { it.readBytes().decodeToString() }

    /** `pt-BR` → `PtBr`, `es-419` → `Es419`: the start of the names of a language's blocks. */
    private fun blockName(tag: String): String =
        tag.split('-', '_').joinToString("") { part -> part.lowercase().replaceFirstChar { it.uppercase() } }

    private class Writer(private val config: Config, private val catalogs: Map<String, Map<String, String>>) {

        private val notice = "Generated from ${config.label} by ${config.command}: do not edit."
        private val reference = catalogs.getValue(config.defaultLanguage)
        private val placeholders = reference.mapValues { placeholders(it.value) }

        /** Whether these are a module's texts ([Config.withModuleOf]). */
        private val module = config.namespace != null

        /** The package of the runtime: the application's, for a module's texts. */
        private val runtimePackage = config.rootPackage ?: config.kotlinPackage

        /** The object of the keys: `MessageKeys`, and `<Prefix>MessageKeys` for a module's, beside the application's. */
        private val keysObject = if (module) "${config.prefix}MessageKeys" else "MessageKeys"

        /** The type of a parameter for a placeholder, in the accessors of `Messages`. */
        private fun accessorType(type: String): String = when (type) {
            "number", "plural" -> "Number"
            "date" -> "LocalDate"
            "datetime" -> "Instant"
            "message" -> "CatalogMessage"
            "select" -> "String"
            else -> "Any?"
        }

        /** The type of a parameter for a placeholder, in the factories of `Message`, and how it becomes an argument. */
        private fun factoryParameter(name: String, type: String): Pair<String, String> = when (type) {
            "number", "plural" -> "Number" to "MessageArgs.number($name)"
            "date" -> "LocalDate" to "MessageArgs.date($name)"
            "datetime" -> "Instant" to "MessageArgs.dateTime($name)"
            "message" -> "Message" to name
            "select" -> "String" to name
            // a message given for a text travels nested; anything else as its text
            else -> "Any" to "($name as? Message ?: $name.toString())"
        }

        private fun uses(vararg types: String): Boolean = placeholders.values.any { p -> p.values.any { it in types } }

        fun runtime(): String = template("Messages.kt.template")
            .replace("__NOTICE__", notice)
            .replace("__PACKAGE__", config.kotlinPackage!!)

        fun kotlin(): String = buildString {
            appendLine("// $notice")
            appendLine("package ${config.kotlinPackage}")
            appendLine()
            val imports = sortedSetOf<String>()
            if (uses("datetime")) imports += "kotlin.time.Instant"
            if (uses("date")) imports += "kotlinx.datetime.LocalDate"
            if (module && config.rootPackage != config.kotlinPackage) {
                imports += "$runtimePackage.MessageCatalog"
                imports += "$runtimePackage.Messages"
                if (uses("message")) imports += "$runtimePackage.CatalogMessage"
            }
            for (import in imports) appendLine("import $import")
            if (imports.isNotEmpty()) appendLine()
            if (!module) languages()
            appendLine(if (module) "/** The keys of the module ${config.namespace}'s catalogs. */" else "/** The keys of the catalogs. */")
            appendLine("object $keysObject {")
            for (key in reference.keys) appendLine("    const val ${constant(key)} = \"$key\"")
            appendLine("}")
            for (key in reference.keys) {
                val params = placeholders.getValue(key)
                appendLine()
                appendLine("/** ${doc(reference.getValue(key))} */")
                val signature = params.entries.joinToString(", ") { (name, type) -> "$name: ${accessorType(type)}" }
                val args = params.keys.joinToString(", ") { "\"$it\" to $it" }
                val call = if (params.isEmpty()) "text($keysObject.${constant(key)})" else "text($keysObject.${constant(key)}, $args)"
                appendLine("fun Messages.${accessor(key)}($signature): String = $call")
            }
            appendLine()
            if (module) moduleCatalog() else ownTexts()
        }

        /** The languages, as an enum class with `Default`, `of(tag)` and `match(tag)`. */
        private fun StringBuilder.languages() {
            appendLine("/** The languages of the catalogs. [Default] is ${config.defaultLanguage}. */")
            appendLine("enum class Language(val tag: String) {")
            for (tag in catalogs.keys) appendLine("    ${enumName(tag)}(\"$tag\"),")
            appendLine("    ;")
            appendLine()
            appendLine("    companion object {")
            appendLine("        val Default: Language = ${enumName(config.defaultLanguage)}")
            appendLine()
            appendLine("        /** The language of the catalog's own tag (`pt-BR`); `null` for any other. */")
            appendLine("        fun of(tag: String?): Language? = entries.firstOrNull { it.tag == tag }")
            appendLine()
            appendLine("        /**")
            appendLine("         * The catalog's language for a platform's tag (`pt-BR`, `pt_BR`, `pt`): the same tag,")
            appendLine("         * else the same language, else [Default].")
            appendLine("         */")
            appendLine("        fun match(tag: String?): Language {")
            appendLine("            val wanted = tag?.replace('_', '-')?.lowercase() ?: return Default")
            appendLine("            return entries.firstOrNull { it.tag.lowercase() == wanted }")
            appendLine("                ?: entries.firstOrNull { it.tag.substringBefore('-').lowercase() == wanted.substringBefore('-') }")
            appendLine("                ?: Default")
            appendLine("        }")
            appendLine("    }")
            appendLine("}")
            appendLine()
        }

        /**
         * The application's own texts, which the runtime reads: `CatalogTexts` (the namespaces of the keys, and the text
         * of a key in a language), and the plural rules of each language.
         */
        private fun StringBuilder.ownTexts() {
            appendLine("/**")
            appendLine(" * The texts of this catalog: each language's in blocks of at most ${config.blockKeys} keys, in key order, each loaded the")
            appendLine(" * first time a key of it is asked.")
            appendLine(" */")
            appendLine("internal object CatalogTexts {")
            appendLine()
            appendLine("    /** The first word of the keys of this catalog: a module's namespace is none of them. */")
            appendLine("    val NAMESPACES: Set<String> = setOf(${namespaces(reference.keys).joinToString(", ") { "\"$it\"" }})")
            appendLine()
            appendLine("    /** The text of [key] in [language] in this catalog; `null` when it has none. */")
            appendLine("    fun text(language: Language, key: String): String? = when (language) {")
            for (tag in catalogs.keys) appendLine("        Language.${enumName(tag)} -> ${blockName(tag)}.text(key)")
            appendLine("    }")
            blocks("    ")
            appendLine("}")
            appendLine()
            appendLine("/** The CLDR plural category of a plain decimal in [language]: [i] its integer digits, [v] its fraction digits, [n] its absolute value. */")
            appendLine("@Suppress(\"UNUSED_PARAMETER\")")
            appendLine("internal fun pluralCategoryOf(language: Language, i: Long, v: Int, n: Double): String = when (language) {")
            for (tag in catalogs.keys) {
                val rules = PluralRules.of(tag)
                if (rules.isEmpty()) {
                    appendLine("    Language.${enumName(tag)} -> \"other\"")
                    continue
                }
                appendLine("    Language.${enumName(tag)} -> when {")
                for (rule in rules) appendLine("        ${rule.condition} -> \"${rule.category}\"")
                appendLine("        else -> \"other\"")
                appendLine("    }")
            }
            appendLine("}")
        }

        /** A module's texts, as the `MessageCatalog` the application adds at start. */
        private fun StringBuilder.moduleCatalog() {
            val name = "${config.prefix}Catalog"
            appendLine("/**")
            appendLine(" * The texts of the module ${config.namespace}, which [Messages] finds once this is added to it at start")
            appendLine(" * (`Messages.add($name)`): each language's in blocks of at most ${config.blockKeys} keys, in key order, each loaded the first")
            appendLine(" * time a key of it is asked.")
            appendLine(" */")
            appendLine("object $name : MessageCatalog {")
            appendLine()
            appendLine("    override val namespace: String = \"${config.namespace}\"")
            appendLine()
            appendLine("    override val languages: List<String> = listOf(${catalogs.keys.joinToString(", ") { "\"$it\"" }})")
            appendLine()
            appendLine("    override fun text(tag: String, key: String): String? = when (tag) {")
            for (tag in catalogs.keys) appendLine("        \"$tag\" -> ${blockName(tag)}.text(key)")
            appendLine("        else -> null")
            appendLine("    }")
            blocks("    ")
            appendLine("}")
        }

        /**
         * The blocks of each language: an object per language that finds a key's block by the first key of each, and an
         * object per block, its map made the first time a key of it is asked. Every language has the same keys, so the
         * same blocks.
         */
        private fun StringBuilder.blocks(indent: String) {
            val chunks = reference.keys.chunked(config.blockKeys).ifEmpty { listOf(emptyList()) }
            appendLine()
            appendLine("$indent/** The first key of each block: a key is in the last block whose first key is not after it. */")
            appendLine("${indent}private val FIRST_KEYS: Array<String> = arrayOf(${chunks.joinToString(", ") { "\"${it.firstOrNull().orEmpty()}\"" }})")
            appendLine()
            appendLine("$indent/** The block [key] would be in, by the first keys. */")
            appendLine("${indent}private fun blockOf(key: String): Int {")
            appendLine("$indent    var low = 0")
            appendLine("$indent    var high = FIRST_KEYS.size - 1")
            appendLine("$indent    while (low < high) {")
            appendLine("$indent        val middle = (low + high + 1) / 2")
            appendLine("$indent        if (FIRST_KEYS[middle] <= key) low = middle else high = middle - 1")
            appendLine("$indent    }")
            appendLine("$indent    return low")
            appendLine("$indent}")
            for ((tag, catalog) in catalogs) {
                val language = blockName(tag)
                appendLine()
                appendLine("$indent/** The texts of $tag. */")
                appendLine("${indent}private object $language {")
                appendLine("$indent    fun text(key: String): String? = when (blockOf(key)) {")
                for (b in chunks.indices) appendLine("$indent        $b -> $language$b.TEXTS[key]")
                appendLine("$indent        else -> null")
                appendLine("$indent    }")
                for ((b, keys) in chunks.withIndex()) {
                    appendLine()
                    appendLine("$indent    private object $language$b {")
                    appendLine("$indent        val TEXTS: Map<String, String> = mapOf(")
                    for (key in keys) appendLine("$indent            \"$key\" to ${kotlinString(catalog.getValue(key))},")
                    appendLine("$indent        )")
                    appendLine("$indent    }")
                }
                appendLine("$indent}")
            }
        }

        fun factories(): String = buildString {
            val texts = config.kotlinPackage!!
            appendLine("// $notice")
            appendLine("package ${config.factoriesPackage}")
            appendLine()
            val imports = sortedSetOf("$texts.$keysObject")
            if (uses("number", "plural", "date", "datetime")) imports += "$runtimePackage.MessageArgs"
            if (uses("date")) imports += "kotlinx.datetime.LocalDate"
            if (uses("datetime")) imports += "kotlin.time.Instant"
            for (import in imports) appendLine("import $import")
            for (key in reference.keys) {
                val params = placeholders.getValue(key).map { (name, type) -> name to factoryParameter(name, type) }
                appendLine()
                appendLine("/** ${doc(reference.getValue(key))} */")
                val signature = params.joinToString(", ") { (name, typed) -> "$name: ${typed.first}" }
                val call = if (params.isEmpty()) "Message($keysObject.${constant(key)})"
                else "Message($keysObject.${constant(key)}, mapOf(${params.joinToString(", ") { (name, typed) -> "\"$name\" to ${typed.second}" }}))"
                appendLine("fun Message.Companion.${accessor(key)}($signature): Message = $call")
            }
        }

        /** The TypeScript [file], with the runtime and the default language's texts, and a file beside it for each other language. */
        fun typeScript(file: Path): Map<Path, String> {
            val stem = file.fileName.toString().removeSuffix(".ts")
            val out = LinkedHashMap<Path, String>()
            out[file] = buildString {
                appendLine("// $notice")
                appendLine()
                // as the view contract writes an enum: a const object and a type of one name, the constants the Kotlin ones
                appendLine("/** The languages of the catalogs, the default first, each by its tag (`Language.PT_BR`). */")
                appendLine("export const Language = {")
                for (tag in catalogs.keys) appendLine("  ${enumName(tag)}: '$tag',")
                appendLine("} as const")
                appendLine("export type Language = (typeof Language)[keyof typeof Language]")
                appendLine()
                appendLine("/** The languages of the catalogs; the first is the default. */")
                appendLine("export const LANGUAGES: readonly Language[] = Object.values(Language)")
                appendLine("export const DEFAULT_LANGUAGE: Language = Language.${enumName(config.defaultLanguage)}")
                appendLine()
                appendLine("export type MessageKey =")
                for (key in reference.keys) appendLine("  | '$key'")
                appendLine()
                appendLine("/** The texts of each language here: the default's always, another's once [loadLanguage] brought them. */")
                appendLine("const TEXTS: Partial<Record<Language, Record<string, string>>> = {")
                appendLine("  '${config.defaultLanguage}': {")
                for ((key, text) in reference) appendLine("    '$key': ${tsString(text)},")
                appendLine("  },")
                appendLine("}")
                appendLine()
                appendLine("/** Where the texts of each language but the default come from: a file of its own, loaded when asked for. */")
                appendLine("const LOADERS: Partial<Record<Language, () => Promise<{ default: Record<string, string> }>>> = {")
                for (tag in catalogs.keys - config.defaultLanguage) appendLine("  '$tag': () => import('./$stem.$tag'),")
                appendLine("}")
                appendLine()
                append(template("messages-runtime.ts.template"))
            }
            for ((tag, catalog) in catalogs) {
                if (tag == config.defaultLanguage) continue
                out[file.resolveSibling("$stem.$tag.ts")] = buildString {
                    appendLine("// $notice")
                    appendLine()
                    appendLine("/** The texts of $tag, which `$stem.ts` loads when they are asked for (`loadLanguage`). */")
                    appendLine("const texts: Record<string, string> = {")
                    for ((key, text) in catalog) appendLine("  '$key': ${tsString(text)},")
                    appendLine("}")
                    appendLine()
                    appendLine("export default texts")
                }
            }
            return out
        }
    }
}
