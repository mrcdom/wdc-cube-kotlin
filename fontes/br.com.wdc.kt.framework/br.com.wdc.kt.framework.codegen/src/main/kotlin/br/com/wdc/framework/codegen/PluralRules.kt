package br.com.wdc.framework.codegen

/**
 * The CLDR cardinal plural rules (`plurals.json`, CLDR 48) of the languages the generated Kotlin texts know, written
 * into them for the catalog's languages: Kotlin has no CLDR of its own on every platform, while the TypeScript
 * runtime asks `Intl.PluralRules` and gets the same categories.
 *
 * A rule is a Kotlin condition over the operands of a plain decimal: `i` the integer digits (`Long`), `v` the number of
 * fraction digits, without trailing zeros (`Int`), `n` the absolute value (`Double`). The exponent of the compact forms
 * is always 0, so the rules that need it are written without it. The first rule that holds gives the category; none,
 * `other`.
 *
 * A language is looked up by its tag, then by its language alone (`pt-PT`, then `pt`). A language not here is added
 * with its rules from CLDR.
 */
object PluralRules {

    /** A category and the condition that gives it. */
    data class Rule(val category: String, val condition: String)

    private const val MILLIONS = "i != 0L && i % 1000000L == 0L && v == 0"

    private val RULES: Map<String, List<Rule>> = linkedMapOf(
        "en" to listOf(Rule("one", "i == 1L && v == 0")),
        "de" to listOf(Rule("one", "i == 1L && v == 0")),
        "it" to listOf(Rule("one", "i == 1L && v == 0"), Rule("many", MILLIONS)),
        "es" to listOf(Rule("one", "n == 1.0"), Rule("many", MILLIONS)),
        "fr" to listOf(Rule("one", "i == 0L || i == 1L"), Rule("many", MILLIONS)),
        "pt" to listOf(Rule("one", "i == 0L || i == 1L"), Rule("many", MILLIONS)),
        "pt-pt" to listOf(Rule("one", "i == 1L && v == 0"), Rule("many", MILLIONS)),
    )

    /** The rules of the language of [tag], in order; refused, naming it, for a language not known. */
    fun of(tag: String): List<Rule> {
        val normalized = tag.replace('_', '-').lowercase()
        return RULES[normalized] ?: RULES[normalized.substringBefore('-')]
            ?: throw IllegalStateException("No plural rules for the language $tag: add its CLDR rules to ${PluralRules::class.qualifiedName}")
    }

    /** Whether the language of [tag] is known. */
    fun knows(tag: String): Boolean = runCatching { of(tag) }.isSuccess
}
