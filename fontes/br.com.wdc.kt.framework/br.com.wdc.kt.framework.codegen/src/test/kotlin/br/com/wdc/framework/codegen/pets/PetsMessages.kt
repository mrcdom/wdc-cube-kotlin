// Generated from src/test/catalog/<language>/*.json by the test catalog's generation (PluralSelectRuntimesTest.config): do not edit.
package br.com.wdc.framework.codegen.pets

/** The languages of the catalogs. [Default] is en-US. */
enum class Language(val tag: String) {
    EnUs("en-US"),
    ItIt("it-IT"),
    PtBr("pt-BR"),
    ;

    companion object {
        val Default: Language = EnUs

        /** The language of a platform's tag (`pt-BR`, `pt_BR`, `pt`): the same tag, else the same language, else [Default]. */
        fun of(tag: String?): Language {
            val wanted = tag?.replace('_', '-')?.lowercase() ?: return Default
            return entries.firstOrNull { it.tag.lowercase() == wanted }
                ?: entries.firstOrNull { it.tag.substringBefore('-').lowercase() == wanted.substringBefore('-') }
                ?: Default
        }
    }
}

/** The keys of the catalogs. */
object MessageKeys {
    const val FormatDate = "format.date"
    const val FormatDateTime = "format.dateTime"
    const val FormatDecimalSeparator = "format.decimalSeparator"
    const val FormatGroupSeparator = "format.groupSeparator"
    const val PetsCount = "pets.count"
    const val PetsExactOne = "pets.exactOne"
    const val PetsOwner = "pets.owner"
    const val PetsPlain = "pets.plain"
    const val PetsSummary = "pets.summary"
}

/** MM/dd/yyyy */
fun Messages.formatDate(): String = text(MessageKeys.FormatDate)

/** MM/dd/yyyy h:mm a */
fun Messages.formatDateTime(): String = text(MessageKeys.FormatDateTime)

/** . */
fun Messages.formatDecimalSeparator(): String = text(MessageKeys.FormatDecimalSeparator)

/** , */
fun Messages.formatGroupSeparator(): String = text(MessageKeys.FormatGroupSeparator)

/** {n, plural, =0 {No pets} one {# pet} other {# pets}} */
fun Messages.petsCount(n: Number): String = text(MessageKeys.PetsCount, "n" to n)

/** {n, plural, =1 {Just one} other {# of them}} */
fun Messages.petsExactOne(n: Number): String = text(MessageKeys.PetsExactOne, "n" to n)

/** {g, select, female {Her pets} male {His pets} other {Their pets}} */
fun Messages.petsOwner(g: String): String = text(MessageKeys.PetsOwner, "g" to g)

/** {n, plural, one {# pet} other {# pets}} */
fun Messages.petsPlain(n: Number): String = text(MessageKeys.PetsPlain, "n" to n)

/** {g, select, female {She has {n, plural, one {# pet} other {# pets}}} other {They have {n, plural, one {# pet} other {# pets}}}}, {name} */
fun Messages.petsSummary(g: String, n: Number, name: Any?): String = text(MessageKeys.PetsSummary, "g" to g, "n" to n, "name" to name)

internal fun catalogOf(language: Language): Map<String, String> = when (language) {
    Language.EnUs -> EnUsCatalog
    Language.ItIt -> ItItCatalog
    Language.PtBr -> PtBrCatalog
}

/** The CLDR plural category of a plain decimal in [language]: [i] its integer digits, [v] its fraction digits, [n] its absolute value. */
@Suppress("UNUSED_PARAMETER")
internal fun pluralCategoryOf(language: Language, i: Long, v: Int, n: Double): String = when (language) {
    Language.EnUs -> when {
        i == 1L && v == 0 -> "one"
        else -> "other"
    }
    Language.ItIt -> when {
        i == 1L && v == 0 -> "one"
        i != 0L && i % 1000000L == 0L && v == 0 -> "many"
        else -> "other"
    }
    Language.PtBr -> when {
        i == 0L || i == 1L -> "one"
        i != 0L && i % 1000000L == 0L && v == 0 -> "many"
        else -> "other"
    }
}

private val EnUsCatalog: Map<String, String> = mapOf(
    "format.date" to "MM/dd/yyyy",
    "format.dateTime" to "MM/dd/yyyy h:mm a",
    "format.decimalSeparator" to ".",
    "format.groupSeparator" to ",",
    "pets.count" to "{n, plural, =0 {No pets} one {# pet} other {# pets}}",
    "pets.exactOne" to "{n, plural, =1 {Just one} other {# of them}}",
    "pets.owner" to "{g, select, female {Her pets} male {His pets} other {Their pets}}",
    "pets.plain" to "{n, plural, one {# pet} other {# pets}}",
    "pets.summary" to "{g, select, female {She has {n, plural, one {# pet} other {# pets}}} other {They have {n, plural, one {# pet} other {# pets}}}}, {name}",
)

private val ItItCatalog: Map<String, String> = mapOf(
    "format.date" to "dd/MM/yyyy",
    "format.dateTime" to "dd/MM/yyyy HH:mm",
    "format.decimalSeparator" to ",",
    "format.groupSeparator" to ".",
    "pets.count" to "{n, plural, =0 {Nessun animale} one {# animale} many {# di animali} other {# animali}}",
    "pets.exactOne" to "{n, plural, =1 {Solo uno} other {# di loro}}",
    "pets.owner" to "{g, select, female {I suoi animali} male {I suoi animali} other {I loro animali}}",
    "pets.plain" to "{n, plural, one {# animale} other {# animali}}",
    "pets.summary" to "{g, select, female {Ha {n, plural, one {# animale} many {# di animali} other {# animali}}} other {Hanno {n, plural, one {# animale} many {# di animali} other {# animali}}}}, {name}",
)

private val PtBrCatalog: Map<String, String> = mapOf(
    "format.date" to "dd/MM/yyyy",
    "format.dateTime" to "dd/MM/yyyy HH:mm",
    "format.decimalSeparator" to ",",
    "format.groupSeparator" to ".",
    "pets.count" to "{n, plural, =0 {Nenhum pet} one {# pet} many {# de pets} other {# pets}}",
    "pets.exactOne" to "{n, plural, =1 {Só um} other {# deles}}",
    "pets.owner" to "{g, select, female {Os pets dela} male {Os pets dele} other {Os pets deles}}",
    "pets.plain" to "{n, plural, one {# pet} other {# pets}}",
    "pets.summary" to "{g, select, female {Ela tem {n, plural, one {# pet} other {# pets}}} other {Eles têm {n, plural, one {# pet} other {# pets}}}}, {name}",
)
