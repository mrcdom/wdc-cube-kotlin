package br.com.wdc.framework.commons.lang

/**
 * A term of a list's order: a field the list offers to order by, ascending or descending. A list orders by its terms
 * in turn, and what they leave tied by its key, ascending.
 *
 * Each layer has its enum of the fields: the criteria's (server-side), the action's contract's, which travels, and the
 * one a view reads in its generated contract. [asFieldsOf] goes from one to the other by the constants' names, so the
 * enums keep the same names and nothing between them is a `when` over texts.
 *
 * It travels as `NAME` or `NAME:desc` in a request and an event ([wire]), as `{"field": "NAME", "descending": true}`
 * in a scope, and by its field's [code][Coded.codeOf] in an address ([code]).
 *
 * @param F the enum of the fields
 */
data class SortTerm<F : Enum<F>>(
    val field: F,
    /** From the largest, the latest, Z to A. */
    val descending: Boolean = false,
) {

    /** As a request and an event carry it: `NAME` ascending, `NAME:desc` descending. */
    // `this.field`: in a getter, `field` alone is the property's own backing field
    val wire: String get() = if (descending) "${this.field.name}:desc" else this.field.name

    /** As an address writes it: the field's [code][Coded.codeOf], and `:desc` when descending (`unitPrice:desc`). */
    val code: String get() = if (descending) "${Coded.codeOf(this.field)}:desc" else Coded.codeOf(this.field)

    companion object {
        /** By [field], ascending. */
        fun <F : Enum<F>> asc(field: F): SortTerm<F> = SortTerm(field, false)

        /** By [field], descending. */
        fun <F : Enum<F>> desc(field: F): SortTerm<F> = SortTerm(field, true)

        /**
         * The term [text] says, in [wire]'s form (`NAME`, `NAME:asc` or `NAME:desc`), its field one of [fields] by
         * name; `null` when it says none of them, another direction, or has a space around it (the API publishes the
         * pattern; a caller that reads typed input trims it first).
         */
        fun <F : Enum<F>> ofWire(text: String?, fields: List<F>): SortTerm<F>? =
            if (text == null || text != text.trim()) null else parse(text, fields) { it.name }

        /**
         * As [ofWire], the field by its [code][Coded.codeOf], as an address writes it ([code]); the spaces around it
         * say nothing.
         */
        fun <F : Enum<F>> ofCode(text: String?, fields: List<F>): SortTerm<F>? = parse(text, fields, Coded::codeOf)

        private fun <F : Enum<F>> parse(text: String?, fields: List<F>, nameOf: (F) -> String): SortTerm<F>? {
            if (text == null) return null
            val trimmed = text.trim()
            val name = trimmed.substringBefore(':')
            val descending = when (if (':' in trimmed) trimmed.substringAfter(':') else "asc") {
                "asc" -> false
                "desc" -> true
                else -> return null
            }
            return fields.firstOrNull { nameOf(it) == name }?.let { SortTerm(it, descending) }
        }
    }
}

/**
 * The same terms over another enum whose constants have the same names, [target]'s: the contract's fields to the
 * criteria's (`action.sort.asFieldsOf(ProductCriteria.Field.entries)`). A name [target] lacks is the application's
 * mistake, which the first use of the list finds.
 *
 * @throws IllegalStateException when [target] has no constant of a term's field's name
 */
fun <T : Enum<T>> List<SortTerm<*>>.asFieldsOf(target: List<T>): List<SortTerm<T>> = map { term ->
    val name = term.field.name
    val field = target.firstOrNull { it.name == name } ?: throw IllegalStateException(
        "${target.firstOrNull()?.let { it::class.simpleName }} has no $name, which ${term.field::class.simpleName} " +
            "has: the two enums of a list's fields keep the same names",
    )
    SortTerm(field, term.descending)
}

/** [asFieldsOf] over [T]'s constants: `action.sort.asFieldsOf<ProductCriteria.Field>()`. */
inline fun <reified T : Enum<T>> List<SortTerm<*>>.asFieldsOf(): List<SortTerm<T>> = asFieldsOf(enumValues<T>().asList())
