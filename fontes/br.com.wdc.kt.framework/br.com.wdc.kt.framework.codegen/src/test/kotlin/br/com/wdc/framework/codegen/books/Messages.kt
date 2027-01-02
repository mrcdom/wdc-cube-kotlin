// Generated from src/test/catalog/<language>/*.json by the test catalog's generation (PluralSelectRuntimesTest.config): do not edit.
package br.com.wdc.framework.codegen.books

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime

/**
 * A text to show, as a key of the catalog and the values of its placeholders: what a presenter gives instead of the
 * text itself, so each view shows it in the user's language. An argument is a [String] (a number, a date and a
 * date-time as [MessageArgs] writes them) or a message of its own, shown in the same language.
 */
interface CatalogMessage {
    val key: String
    val args: Map<String, Any?>
}

/**
 * How a number, a date and a date-time travel as the argument of a message: as text, which the view formats in the
 * user's language by the type the placeholder declares (`{max,number}`, `{day,date}`, `{at,datetime}`,
 * `{n, plural, …}`).
 */
object MessageArgs {

    /**
     * A number as the platforms write it, maybe with an exponent (`1E+3`): not `NaN` nor `Infinity`, nor an exponent
     * that would make a text of thousands of zeros.
     */
    private val DECIMAL = Regex("-?\\d+(\\.\\d+)?([eE][+-]?\\d{1,3})?")

    /**
     * A plain decimal, without exponent (`1234.5`, `-3`, `12345678.5`, `0.0001`): the digits of the number's text, its
     * exponent moved into the point. A [Double] or a [Float] goes without the zeros that end its fraction (`3.0` is
     * `3`); a `BigDecimal` keeps them, for they are its scale (`10.00`). A number that is not finite, or whose exponent
     * has more than three digits, goes as its text and shows as it is.
     */
    fun number(value: Number): String {
        val text = value.toString()
        return if (DECIMAL.matches(text)) plain(text, trimmed = value is Double || value is Float) else text
    }

    /** A date: ISO (`2026-12-18`). */
    fun date(value: LocalDate): String = value.toString()

    /** A date-time: an ISO instant (`2026-12-18T13:40:00Z`). */
    fun dateTime(value: Instant): String = value.toString()

    /** A number's text, maybe with an exponent (`1.23456785E7`, `1.0E-4`, `1e+21`), as a plain decimal. */
    private fun plain(text: String, trimmed: Boolean): String {
        val e = text.indexOfFirst { it == 'E' || it == 'e' }
        val exponent = if (e < 0) 0 else text.substring(e + 1).removePrefix("+").toInt()
        val negative = text.startsWith("-")
        val mantissa = (if (e < 0) text else text.substring(0, e)).removePrefix("-")
        val dot = mantissa.indexOf('.')
        val digits = mantissa.replace(".", "")
        val point = (if (dot < 0) mantissa.length else dot) + exponent
        val (whole, fraction) = when {
            point <= 0 -> "0" to "0".repeat(-point) + digits
            point >= digits.length -> digits + "0".repeat(point - digits.length) to ""
            else -> digits.substring(0, point) to digits.substring(point)
        }
        val w = whole.trimStart('0').ifEmpty { "0" }
        val f = if (trimmed) fraction.trimEnd('0') else fraction
        val out = if (f.isEmpty()) w else "$w.$f"
        return if (negative && out.any { it in '1'..'9' }) "-$out" else out
    }
}

/**
 * The texts of a module of the application: a catalog of its own, generated with `withModuleOf`, whose keys all start
 * with its [namespace] and a dot. The application adds each module's at start ([Messages.add]), and [Messages] finds a
 * key in the module its namespace names.
 */
interface MessageCatalog {

    /** The first word of every key of the module. */
    val namespace: String

    /** The tags of the module's languages, the default first. */
    val languages: List<String>

    /** The text of [key] in the language of [tag], one of [languages]; `null` when it has none. */
    fun text(tag: String, key: String): String?
}

/**
 * The UI texts in one [language]: each key of the catalog, with its placeholders filled. A key missing in the
 * language falls back to the default language's text, and then to the key itself. The typed accessors
 * (`messages.cartTitle()`, one per key) are generated next to this class; a module's, next to its catalog, which is
 * added at start ([add]).
 *
 * A placeholder is `{name}`, shown as it is, or `{name,type}`, formatted by its type: `number`, a plain decimal with
 * the language's separators (`format.groupSeparator`, `format.decimalSeparator`); `date`, an ISO date with
 * `format.date`; `datetime`, an ISO instant with `format.dateTime`, in the device's time zone; `message`, a message
 * of its own ([CatalogMessage]) in the same language. Two choose a text of their own:
 * - `{n, plural, =0 {no books} one {# book} other {# books}}`: a plain decimal; the branch of an exact match (`=0`,
 *   `=1`) first, then of the number's CLDR plural category in the language, then `other`; `#` in the branch is the
 *   number, with the language's separators;
 * - `{x, select, novel {a novel} other {a book}}`: a text, such as an enum's name; its branch, else `other`.
 *
 * A branch is a text of its own, with placeholders, another plural or select among them. A value that does not read
 * as its type shows as it is; a placeholder without an argument stays as it is; an argument given as `null` shows as
 * nothing.
 */
class Messages(val language: Language) {

    @OptIn(ExperimentalAtomicApi::class)
    companion object {
        /** The texts for a language tag as a platform gives it (`pt-BR`, `pt_BR`, `en`…): see [Language.match]. */
        fun of(tag: String?): Messages = Messages(Language.match(tag))

        /** The modules' catalogs added, by namespace. */
        private val modules = AtomicReference<Map<String, MessageCatalog>>(emptyMap())

        /**
         * Adds a module's texts: its keys are found from now on. A namespace this catalog's keys use, one added
         * already, or a language this catalog does not have is refused.
         */
        fun add(catalog: MessageCatalog) {
            val namespace = catalog.namespace
            require(namespace !in CatalogTexts.NAMESPACES) { "The namespace $namespace is the application's catalog's" }
            catalog.languages.firstOrNull { Language.of(it) == null }?.let { tag ->
                throw IllegalArgumentException("The module $namespace has the language $tag, which the application's catalog has not")
            }
            while (true) {
                val added = modules.load()
                require(namespace !in added) { "The namespace $namespace is added already" }
                if (modules.compareAndSet(added, added + (namespace to catalog))) return
            }
        }

        /** The text of [key] in [language], in this catalog or in its module's; `null` when none has it. */
        private fun find(language: Language, key: String): String? =
            CatalogTexts.text(language, key) ?: modules.load()[key.substringBefore('.', "")]?.text(language.tag, key)

        private val PLAIN_DECIMAL = Regex("^(-?)(\\d+)(?:\\.(\\d+))?$")
        private val ISO_DATE = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$")
        private val ISO_INSTANT = Regex("^(\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2})(:\\d{2}(?:\\.\\d+)?)?(Z|[+-]\\d{2}:\\d{2})$")
        private val RUN = Regex("(.)\\1*")

        /** The index of the brace that closes the one at [open]; -1 when none does. */
        private fun closing(text: String, open: Int): Int {
            var depth = 0
            for (i in open until text.length) {
                when (text[i]) {
                    '{' -> depth++
                    '}' -> if (--depth == 0) return i
                }
            }
            return -1
        }

        /** The branches of a plural or a select: selector → text. */
        private fun branches(spec: String): Map<String, String> {
            val out = HashMap<String, String>()
            var i = 0
            while (i < spec.length) {
                while (i < spec.length && spec[i].isWhitespace()) i++
                val start = i
                while (i < spec.length && spec[i] != '{' && !spec[i].isWhitespace()) i++
                val selector = spec.substring(start, i)
                while (i < spec.length && spec[i].isWhitespace()) i++
                val close = if (i < spec.length && spec[i] == '{') closing(spec, i) else -1
                if (close < 0) break
                out[selector] = spec.substring(i + 1, close)
                i = close + 1
            }
            return out
        }

        /** A plain decimal without the zeros that end its fraction (`1.50` → `1.5`, `2.0` → `2`). */
        private fun trimZeros(value: String): String {
            val dot = value.indexOf('.')
            if (dot < 0) return value
            val end = value.trimEnd('0').length
            return value.substring(0, if (end == dot + 1) dot else end)
        }
    }

    private fun raw(key: String): String = find(language, key) ?: find(Language.Default, key) ?: key

    /** The text of [key], each placeholder replaced by the argument of its name, formatted by its type. */
    fun text(key: String, args: Map<String, Any?> = emptyMap()): String {
        val pattern = raw(key)
        if (args.isEmpty()) return pattern
        return render(pattern, args, null)
    }

    fun text(key: String, vararg args: Pair<String, Any?>): String = text(key, args.toMap())

    /** The text of a presenter's [message], its nested messages alike. */
    fun text(message: CatalogMessage): String = text(message.key, message.args)

    /** A civil date with this language's `format.date` (`MM/dd/yyyy` in en-US). */
    fun date(year: Int, month: Int, day: Int): String = pattern(raw(MessageKeys.FormatDate), year, month, day, 0, 0, 0)

    /** A plain decimal (`-1234.5`) with this language's separators (`-1,234.5`, `-1.234,5`); anything else as it is. */
    fun numberText(value: String): String {
        val match = PLAIN_DECIMAL.matchEntire(value) ?: return value
        val (sign, whole, fraction) = match.destructured
        val group = raw(MessageKeys.FormatGroupSeparator)
        val grouped = buildString {
            for (i in whole.indices) {
                if (i > 0 && (whole.length - i) % 3 == 0) append(group)
                append(whole[i])
            }
        }
        return sign + grouped + if (match.groups[3] == null) "" else raw(MessageKeys.FormatDecimalSeparator) + fraction
    }

    /** An ISO date (`2026-12-18`) with this language's `format.date`; anything else as it is. */
    fun dateText(value: String): String {
        val match = ISO_DATE.matchEntire(value) ?: return value
        val (year, month, day) = match.destructured.toList().map(String::toInt)
        if (runCatching { LocalDate(year, month, day) }.isFailure) return value
        return pattern(raw(MessageKeys.FormatDate), year, month, day, 0, 0, 0)
    }

    /**
     * An ISO instant (`2026-12-18T13:40:00Z`, or with an offset such as `-03:00`) with this language's
     * `format.dateTime`, in the device's time zone; anything else as it is.
     */
    fun dateTimeText(value: String): String {
        val match = ISO_INSTANT.matchEntire(value) ?: return value
        val seconds = match.groupValues[2].ifEmpty { ":00" }
        val instant = runCatching { Instant.parse(match.groupValues[1] + seconds + match.groupValues[3]) }.getOrNull()
            ?: return value
        val local = instant.toLocalDateTime(TimeZoneContext.System.currentTimeZone())
        return pattern(raw(MessageKeys.FormatDateTime), local.year, local.month.ordinal + 1, local.day, local.hour, local.minute, local.second)
    }

    /** The CLDR plural category (`one`, `many`, `other`…) of a plain decimal in this language; `other` for anything else. */
    fun pluralCategory(value: String): String {
        val plain = trimZeros(value.removePrefix("-"))
        val dot = plain.indexOf('.')
        val whole = if (dot < 0) plain else plain.substring(0, dot)
        val fraction = if (dot < 0) "" else plain.substring(dot + 1)
        val digits = Regex("\\d+")
        if (!digits.matches(whole) || dot >= 0 && !digits.matches(fraction) || whole.length > 18) return "other"
        return pluralCategoryOf(language, whole.toLong(), fraction.length, plain.toDouble())
    }

    /** [text] with the placeholders replaced; `#` is the number of the plural it is in, when it is in one. */
    private fun render(text: String, args: Map<String, Any?>, pound: String?): String {
        val out = StringBuilder(text.length + 16)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '#' && pound != null) {
                out.append(pound)
                i++
                continue
            }
            val close = if (c == '{') closing(text, i) else -1
            if (close > i) {
                out.append(placeholder(text.substring(i + 1, close), args, pound) ?: text.substring(i, close + 1))
                i = close + 1
                continue
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    /** A placeholder's text, from what is inside its braces; `null` when it has no argument. */
    private fun placeholder(inner: String, args: Map<String, Any?>, pound: String?): String? {
        val comma = inner.indexOf(',')
        val name = (if (comma < 0) inner else inner.substring(0, comma)).trim()
        if (!args.containsKey(name)) return null
        val value = args[name]
        if (comma < 0) return argument("", value)
        val rest = inner.substring(comma + 1)
        val second = rest.indexOf(',')
        val type = (if (second < 0) rest else rest.substring(0, second)).trim()
        if (second < 0 || type != "plural" && type != "select") return argument(type, value)
        val branches = branches(rest.substring(second + 1))
        val plain = plainOf(value)
        if (type == "select") return render(branches[plain] ?: branches["other"] ?: "", args, pound)
        val branch = branches["=" + trimZeros(plain)] ?: branches[pluralCategory(plain)] ?: branches["other"]
        return render(branch ?: "", args, numberText(plain))
    }

    private fun plainOf(value: Any?): String = when (value) {
        null -> ""
        is Number -> MessageArgs.number(value)
        is LocalDate -> MessageArgs.date(value)
        is Instant -> MessageArgs.dateTime(value)
        else -> value.toString()
    }

    private fun argument(type: String, value: Any?): String {
        if (value == null) return ""
        if (value is CatalogMessage) return text(value)
        val plain = plainOf(value)
        return when (type) {
            "number" -> numberText(plain)
            "date" -> dateText(plain)
            "datetime" -> dateTimeText(plain)
            else -> plain
        }
    }

    /**
     * Formats with a pattern of the catalog: `yyyy`/`yy` year, `MM`/`M` month, `dd`/`d` day, `HH`/`H` hour of the day,
     * `hh`/`h` hour on the 12-hour clock, `mm`/`m` minute, `ss`/`s` second, `a` AM/PM; any other character as it is.
     */
    private fun pattern(format: String, year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): String =
        RUN.replace(format) { match ->
            val run = match.value
            fun pad(value: Int) = value.toString().padStart(run.length, '0')
            when (run[0]) {
                'y' -> if (run.length == 2) pad(year % 100) else pad(year)
                'M' -> pad(month)
                'd' -> pad(day)
                'H' -> pad(hour)
                'h' -> pad(if (hour % 12 == 0) 12 else hour % 12)
                'm' -> pad(minute)
                's' -> pad(second)
                'a' -> if (hour < 12) "AM" else "PM"
                else -> run
            }
        }
}
