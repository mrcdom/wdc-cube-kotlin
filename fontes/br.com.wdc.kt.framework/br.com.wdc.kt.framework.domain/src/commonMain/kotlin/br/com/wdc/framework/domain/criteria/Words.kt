package br.com.wdc.framework.domain.criteria

import kotlin.jvm.JvmStatic

/**
 * The rule of folded text and of words, the same in every backend: what [TextCriterion.flike] compares, and what
 * [TextCriterion.matchingWords] splits.
 *
 * **A folded text has no combining marks and is in lower case**: `Farmácia São` is `farmacia sao`, `Straße` is
 * `strasse`. Exactly: the canonical decomposition, the marks removed, the letters of [FOLDS] spelled out, then the
 * lower case. Nothing else is folded: a compatibility ligature (`ﬁ`, `ĳ`) stays as it is.
 * **A word is a longest run of letters and digits, once folded.** A text matches the words asked for when **each** of
 * them is the start of **some** word of the field: `farm sao` matches `Farmácia São José`; `s.a.` asks for `s` and
 * `a`; `São-José` has the words `sao` and `jose`. A word of [MAX_WORD] characters or more (a hash, a base64 with no
 * separator) is no word for the search: it is neither looked for nor found, on every backend.
 *
 * The rule is the library's, not the database's: left to themselves the engines fold and split differently, and the
 * same criteria would answer differently in each. The database answers through the functions of `FoldedText`
 * (`framework-jooq`), written from this same rule; on H2 they are this object itself ([fold], [matchesText]).
 *
 * The canonical decomposition is the platform's (`java.text.Normalizer` on the JVM, `String.normalize` in the browser,
 * Foundation on iOS); the classes of characters are those of the platform's regular expressions. The JVM is the
 * reference: the SQL of `FoldedText` is generated from it, once, by the JVM that runs the migration — a later JVM
 * with a newer Unicode may fold new characters differently until the functions are made again.
 */
object Words {

    /**
     * Letters that lose no mark under canonical decomposition but that accent removal folds: `ß` is `ss`, `ø` is `o`.
     * In their order: the SQL written from them is the same text on every run.
     */
    val FOLDS: Map<String, String> = linkedMapOf(
        "ß" to "ss",
        "ẞ" to "ss",
        "æ" to "ae",
        "Æ" to "ae",
        "œ" to "oe",
        "Œ" to "oe",
        "ø" to "o",
        "Ø" to "o",
        "đ" to "d",
        "Đ" to "d",
        "ð" to "d",
        "Ð" to "d",
        "ł" to "l",
        "Ł" to "l",
        "þ" to "th",
        "Þ" to "th",
        "ı" to "i",
    )

    /**
     * The words of this many characters (code points) or more are left out of [split], so of [matches]: the text
     * search of PostgreSQL keeps a word of at most 2047 bytes, and the rule holds the same on every backend.
     */
    const val MAX_WORD: Int = 512

    /** A combining mark (`\p{M}`): what [fold] removes after the canonical decomposition (NFD). */
    val MARK: Regex = Regex("\\p{M}")

    /** A character of a word (`[\p{L}\p{N}]`): a letter or a digit. Anything else separates words. */
    val WORD_CHARACTER: Regex = Regex("[\\p{L}\\p{N}]")

    private val MARKS = Regex("\\p{M}+")
    private val NOT_A_WORD = Regex("[^\\p{L}\\p{N}]+")

    /**
     * The text without accents and in lower case: `Farmácia São` → `farmacia sao`, `Straße` → `strasse`. `null` for
     * `null`: as the SQL function, which is `STRICT`.
     */
    @JvmStatic
    fun fold(text: String?): String? {
        if (text == null) return null
        val unmarked = MARKS.replace(canonicalDecomposition(text), "")
        val out = StringBuilder(unmarked.length)
        var i = 0
        while (i < unmarked.length) {
            // a code point: a surrogate pair is one character, never folded (FOLDS holds none)
            val pair = unmarked[i].isHighSurrogate() && i + 1 < unmarked.length && unmarked[i + 1].isLowSurrogate()
            val size = if (pair) 2 else 1
            val ch = unmarked.substring(i, i + size)
            out.append(FOLDS[ch] ?: ch)
            i += size
        }
        return out.toString().lowercase()
    }

    /**
     * The words of the text, folded, in order, repeats kept: `Farmácia São-José 12A` → `farmacia`, `sao`, `jose`,
     * `12a`. None for `null`; none of [MAX_WORD] characters or more.
     */
    fun split(text: String?): List<String> = allWords(text).filter { codePoints(it) < MAX_WORD }

    /**
     * `true` when the text has a word, of any length: a text a search may ask with. Asked only with words of
     * [MAX_WORD] characters or more, the search finds nothing.
     */
    fun hasWord(text: String?): Boolean = allWords(text).isNotEmpty()

    private fun allWords(text: String?): List<String> {
        val folded = fold(text) ?: return emptyList()
        return NOT_A_WORD.split(folded).filter { it.isNotEmpty() }
    }

    private fun codePoints(word: String): Int = word.count { !it.isLowSurrogate() }

    /**
     * `true` when the text matches the words asked for: each of them starts some word of the text. No word asked for
     * matches nothing: the criterion never asks with none, but a query made only of words of [MAX_WORD] characters or
     * more splits into none.
     */
    fun matches(text: String?, asked: List<String>): Boolean {
        if (asked.isEmpty()) return false
        val own = split(text)
        return asked.all { word -> own.any { it.startsWith(word) } }
    }

    /**
     * [matches] with the words of [query]: the function `wdc_words_match` of H2, which has no text search of its own.
     * `null` for a `null` text or query, as a `STRICT` function.
     */
    @JvmStatic
    fun matchesText(text: String?, query: String?): Boolean? {
        if (text == null || query == null) return null
        return matches(text, split(query))
    }
}

/** The canonical decomposition (NFD) of the text, by the platform. */
internal expect fun canonicalDecomposition(text: String): String
