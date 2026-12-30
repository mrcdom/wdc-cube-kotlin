// Generated from src/test/catalog/<language>/*.json by the test catalog's generation (PluralSelectRuntimesTest.config): do not edit.
package br.com.wdc.framework.codegen.books

/** The languages of the catalogs. [Default] is en-US. */
enum class Language(val tag: String) {
    EN_US("en-US"),
    IT_IT("it-IT"),
    PT_BR("pt-BR"),
    ;

    companion object {
        val Default: Language = EN_US

        /** The language of the catalog's own tag (`pt-BR`); `null` for any other. */
        fun of(tag: String?): Language? = entries.firstOrNull { it.tag == tag }

        /**
         * The catalog's language for a platform's tag (`pt-BR`, `pt_BR`, `pt`): the same tag,
         * else the same language, else [Default].
         */
        fun match(tag: String?): Language {
            val wanted = tag?.replace('_', '-')?.lowercase() ?: return Default
            return entries.firstOrNull { it.tag.lowercase() == wanted }
                ?: entries.firstOrNull { it.tag.substringBefore('-').lowercase() == wanted.substringBefore('-') }
                ?: Default
        }
    }
}

/** The keys of the catalogs. */
object MessageKeys {
    const val BooksCount = "books.count"
    const val BooksExactOne = "books.exactOne"
    const val BooksOwner = "books.owner"
    const val BooksPlain = "books.plain"
    const val BooksSummary = "books.summary"
    const val FormatDate = "format.date"
    const val FormatDateTime = "format.dateTime"
    const val FormatDecimalSeparator = "format.decimalSeparator"
    const val FormatGroupSeparator = "format.groupSeparator"
}

/** {n, plural, =0 {No books} one {# book} other {# books}} */
fun Messages.booksCount(n: Number): String = text(MessageKeys.BooksCount, "n" to n)

/** {n, plural, =1 {Just one} other {# of them}} */
fun Messages.booksExactOne(n: Number): String = text(MessageKeys.BooksExactOne, "n" to n)

/** {g, select, female {Her books} male {His books} other {Their books}} */
fun Messages.booksOwner(g: String): String = text(MessageKeys.BooksOwner, "g" to g)

/** {n, plural, one {# book} other {# books}} */
fun Messages.booksPlain(n: Number): String = text(MessageKeys.BooksPlain, "n" to n)

/** {g, select, female {She has {n, plural, one {# book} other {# books}}} other {They have {n, plural, one {# book} other {# books}}}}, {name} */
fun Messages.booksSummary(g: String, n: Number, name: Any?): String = text(MessageKeys.BooksSummary, "g" to g, "n" to n, "name" to name)

/** MM/dd/yyyy */
fun Messages.formatDate(): String = text(MessageKeys.FormatDate)

/** MM/dd/yyyy h:mm a */
fun Messages.formatDateTime(): String = text(MessageKeys.FormatDateTime)

/** . */
fun Messages.formatDecimalSeparator(): String = text(MessageKeys.FormatDecimalSeparator)

/** , */
fun Messages.formatGroupSeparator(): String = text(MessageKeys.FormatGroupSeparator)

internal fun catalogOf(language: Language): Map<String, String> = when (language) {
    Language.EN_US -> EN_US_CATALOG
    Language.IT_IT -> IT_IT_CATALOG
    Language.PT_BR -> PT_BR_CATALOG
}

/** The CLDR plural category of a plain decimal in [language]: [i] its integer digits, [v] its fraction digits, [n] its absolute value. */
@Suppress("UNUSED_PARAMETER")
internal fun pluralCategoryOf(language: Language, i: Long, v: Int, n: Double): String = when (language) {
    Language.EN_US -> when {
        i == 1L && v == 0 -> "one"
        else -> "other"
    }
    Language.IT_IT -> when {
        i == 1L && v == 0 -> "one"
        i != 0L && i % 1000000L == 0L && v == 0 -> "many"
        else -> "other"
    }
    Language.PT_BR -> when {
        i == 0L || i == 1L -> "one"
        i != 0L && i % 1000000L == 0L && v == 0 -> "many"
        else -> "other"
    }
}

private val EN_US_CATALOG: Map<String, String> = mapOf(
    "books.count" to "{n, plural, =0 {No books} one {# book} other {# books}}",
    "books.exactOne" to "{n, plural, =1 {Just one} other {# of them}}",
    "books.owner" to "{g, select, female {Her books} male {His books} other {Their books}}",
    "books.plain" to "{n, plural, one {# book} other {# books}}",
    "books.summary" to "{g, select, female {She has {n, plural, one {# book} other {# books}}} other {They have {n, plural, one {# book} other {# books}}}}, {name}",
    "format.date" to "MM/dd/yyyy",
    "format.dateTime" to "MM/dd/yyyy h:mm a",
    "format.decimalSeparator" to ".",
    "format.groupSeparator" to ",",
)

private val IT_IT_CATALOG: Map<String, String> = mapOf(
    "books.count" to "{n, plural, =0 {Nessun libro} one {# libro} many {# di libri} other {# libri}}",
    "books.exactOne" to "{n, plural, =1 {Solo uno} other {# di loro}}",
    "books.owner" to "{g, select, female {I suoi libri} male {I suoi libri} other {I loro libri}}",
    "books.plain" to "{n, plural, one {# libro} other {# libri}}",
    "books.summary" to "{g, select, female {Ha {n, plural, one {# libro} many {# di libri} other {# libri}}} other {Hanno {n, plural, one {# libro} many {# di libri} other {# libri}}}}, {name}",
    "format.date" to "dd/MM/yyyy",
    "format.dateTime" to "dd/MM/yyyy HH:mm",
    "format.decimalSeparator" to ",",
    "format.groupSeparator" to ".",
)

private val PT_BR_CATALOG: Map<String, String> = mapOf(
    "books.count" to "{n, plural, =0 {Nenhum livro} one {# livro} many {# de livros} other {# livros}}",
    "books.exactOne" to "{n, plural, =1 {Só um} other {# deles}}",
    "books.owner" to "{g, select, female {Os livros dela} male {Os livros dele} other {Os livros deles}}",
    "books.plain" to "{n, plural, one {# livro} other {# livros}}",
    "books.summary" to "{g, select, female {Ela tem {n, plural, one {# livro} other {# livros}}} other {Eles têm {n, plural, one {# livro} other {# livros}}}}, {name}",
    "format.date" to "dd/MM/yyyy",
    "format.dateTime" to "dd/MM/yyyy HH:mm",
    "format.decimalSeparator" to ",",
    "format.groupSeparator" to ".",
)
