package br.com.wdc.framework.domain.repository

import br.com.wdc.framework.domain.criteria.Words
import br.com.wdc.framework.domain.exception.InvalidRequestException
import com.ionspin.kotlin.bignum.decimal.BigDecimal

/**
 * The values of a field under a criteria, with how many rows hold each: what a filter panel offers for a field, and
 * what an autocomplete suggests ([DistinctValuesRepository]).
 *
 * @param values the values, in the order of the [Options]
 * @property more `true` when the rows hold more values than came back: the list is not the whole domain. Never cut in
 *   silence.
 */
class DistinctValues(values: List<Value>, val more: Boolean) {

    /** The values, in the order of the [Options]: a copy of the list given. */
    val values: List<Value> = values.toList()

    override fun equals(other: Any?): Boolean = other is DistinctValues && values == other.values && more == other.more

    override fun hashCode(): Int = 31 * values.hashCode() + more.hashCode()

    override fun toString(): String = "DistinctValues(values=$values, more=$more)"

    /**
     * A value of the field, and how many rows hold it.
     *
     * @property value the value; `null` is the blank: the rows with no value
     * @property count how many rows hold it
     * @property label the value's label, when [Options.label] names the field that holds it: `null` for the rows with a
     *   value and no label, for the blank, and when no label was asked for
     */
    data class Value(val value: Any?, val count: Long, val label: String? = null)

    /**
     * How the values are read.
     *
     * @property limit how many values come back, 1 to [MAX_LIMIT]: more than a page of rows, so that a whole domain
     *   (the cities of a country) comes in one call. More are not an error: [DistinctValues.more].
     * @property text only the values whose text has this one, accents and case aside: the exact one first, then those
     *   that start with it, then those that have it elsewhere. For an autocomplete. A text field only; a text with
     *   nothing but spaces finds nothing. `null`: every value.
     * @property blank whether the blank comes, first, when some row has no value: the "(Blank)" of a filter. Never
     *   with a text.
     * @property label another text field of the bean that labels each value: a code and its name (`3550308`,
     *   `São Paulo - SP`). The values then come in the order of their labels, and a text is looked for in the label.
     *   A value with two labels comes once for each; one with none comes after the labelled ones. `null`: none.
     */
    data class Options(val limit: Int, val text: String? = null, val blank: Boolean = true, val label: String? = null) {

        /** Only the values that have the text; the blank does not come. */
        fun withText(text: String?): Options = copy(text = text, blank = false)

        fun withBlank(blank: Boolean): Options = copy(blank = blank)

        fun withLabel(label: String?): Options = copy(label = label)

        companion object {
            /** The first [limit] values, the blank among them, with no text and no label. */
            fun limit(limit: Int): Options = Options(limit)
        }
    }

    // :: The rule every backend orders the values it read by
    companion object {

        /**
         * The candidates a backend reads before it orders them by the rule: an engine reads values in an order of its
         * own (the code points on H2, the column's collation on PostgreSQL), and the exact one or the shortest may lie
         * beyond the first ones.
         *
         * **The limit of the rule.** Up to [candidates] values (for one search: the values that start with the text,
         * then those that have it), every backend reads them all and gives the same answer. Past it, each cuts the
         * candidates in its own order before the rule orders them, so two backends may answer different values, both
         * with [more] set.
         */
        const val CANDIDATES = 300

        /**
         * The most values a call returns: above the cap of a page of rows ([RowCap.MAX_ROWS]), because a value is
         * small and a filter of a list may offer a whole domain at once.
         */
        const val MAX_LIMIT = 10_000

        /**
         * The options, checked: the limit, and the text folded (`""` when it has nothing but spaces: no value
         * matches).
         *
         * @throws InvalidRequestException if the limit is out of range, the label is empty, or the blank is asked for
         *   with a text
         */
        fun check(options: Options): Options {
            if (options.label != null && options.label.isEmpty()) {
                throw InvalidRequestException("distinct values take the name of a label field, not an empty one")
            }
            if (options.limit !in 1..MAX_LIMIT) {
                throw InvalidRequestException("distinct values take a limit of 1 to $MAX_LIMIT, not ${options.limit}")
            }
            val text = options.text ?: return options
            if (options.blank) {
                throw InvalidRequestException("distinct values with a text take no blank")
            }
            return Options(options.limit, Words.fold(text.trim()), false, options.label)
        }

        /** How many candidates to read for a limit: [CANDIDATES], or one more than the limit if that is more. */
        fun candidates(limit: Int): Int = maxOf(CANDIDATES, limit + 1)

        /**
         * The answer from the candidates a backend read: in the order of the rule, cut to the limit.
         *
         * Without a text, the blank first and then the values, by their folded text (numbers by value). With a text,
         * the values that have it (folded), the exact one first, then those that start with it, then the rest, each
         * group by its folded text. With a label, by the label first, and a text is looked for in it.
         *
         * @param checked the options as [check] gave them
         * @param more whether the backend left values out of the candidates
         * @param labelled whether the candidates carry labels
         */
        fun answer(candidates: List<Value>, checked: Options, more: Boolean, labelled: Boolean): DistinctValues {
            if (checked.text == "") return DistinctValues(emptyList(), false)
            val compare = Comparator<Value> { a, b ->
                if (labelled && a.label != b.label) {
                    if (a.label == null) return@Comparator 1
                    if (b.label == null) return@Comparator -1
                    val byLabel = compareRaw(a.label, b.label)
                    if (byLabel != 0) return@Comparator byLabel
                }
                compareRaw(a.value, b.value)
            }
            val asked = checked.text
            val values = if (asked == null) {
                candidates.sortedWith { a, b ->
                    when {
                        a.value == null -> if (b.value == null) 0 else -1
                        b.value == null -> 1
                        else -> compare.compare(a, b)
                    }
                }
            } else {
                val byRank = compareBy<Pair<Value, Int>> { it.second }
                candidates
                    .filter { it.value != null && (!labelled || it.label != null) }
                    .map { it to rankOf(Words.fold((if (labelled) it.label else it.value).toString())!!, asked) }
                    .filter { (_, rank) -> rank < 3 }
                    .sortedWith(byRank.then { x, y -> compare.compare(x.first, y.first) })
                    .map { it.first }
            }
            val cut = if (values.size > checked.limit) values.subList(0, checked.limit) else values
            return DistinctValues(cut, more || values.size > checked.limit)
        }

        /** 0 the text itself, 1 starts with it, 2 has it, 3 does not have it; both folded. */
        private fun rankOf(folded: String, asked: String): Int {
            if (folded == asked) return 0
            val at = folded.indexOf(asked)
            return if (at == 0) 1 else if (at > 0) 2 else 3
        }

        private fun compareRaw(a: Any?, b: Any?): Int {
            if (a is Number && b is Number) {
                return BigDecimal.parseString(a.toString()).compareTo(BigDecimal.parseString(b.toString()))
            }
            val ra = a.toString()
            val rb = b.toString()
            val byFolded = Words.fold(ra)!!.compareTo(Words.fold(rb)!!)
            return if (byFolded != 0) byFolded else ra.compareTo(rb)
        }
    }
}
