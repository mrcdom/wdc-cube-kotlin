package br.com.wdc.framework.jooq

import br.com.wdc.framework.domain.exception.InvalidRequestException

/**
 * One value computed per group of an aggregate ([AggregateSpec]): a function over a field of the mapping, by its name
 * (`"price"`), or over an expression of its table (`{ t, ctx -> t.PRICE.mul(t.QUANTITY) }`).
 *
 * - [count]: the rows of the group;
 * - [countDistinct]: the distinct values in the group, nulls aside;
 * - [sum], [avg], [min], [max]: over the values, nulls aside, and `null` when there is none. A sum of whole numbers is
 *   a `Long`, of a decimal a `BigDecimal`, of anything else a `Double`; an average is a `Double`; a minimum and a
 *   maximum read as the field reads;
 * - [sumOf]: the sum of several fields of each row, a field without a value counting 0 — the sum of their sums, as one
 *   measure that orders the groups; `null` when no row has a value in any of them;
 * - [first], [last]: the value in the row with the lowest (highest) `by` — the rows with no `by` aside, `null` when
 *   none has one. A tie on `by` answers the value of any of the tied rows.
 *
 * A measure is immutable: [filtered] and [withScale] answer a copy.
 *
 * @param T the mapping's table
 */
class Measure<T> private constructor(
    /** The function the measure computes. */
    val function: Function,
    internal val over: Source<T>?,
    internal val of: List<Source<T>>,
    internal val by: Source<T>?,
    internal val scale: Int?,
    internal val where: JsonConditions<T>?,
) {

    /** The functions a measure computes over the rows of a group. */
    enum class Function { COUNT, COUNT_DISTINCT, SUM, SUM_OF, AVG, MIN, MAX, FIRST, LAST }

    /** What a measure is over: a field of the mapping by name, or an expression of its table. */
    internal class Source<T> private constructor(val field: String?, val expression: JsonExpression<T>?) {
        companion object {
            fun <T> of(field: String?): Source<T> {
                if (field.isNullOrEmpty()) {
                    throw InvalidRequestException("aggregate: a measure needs the name of a field")
                }
                return Source(field, null)
            }

            fun <T> of(expression: JsonExpression<T>): Source<T> = Source(null, expression)
        }
    }

    /**
     * The measure over the rows of its group that also meet [where] (`FILTER (WHERE …)`); the groups are the same. A
     * group none of whose rows meet it answers as over no row: a count 0, the others `null`.
     */
    fun filtered(where: JsonConditions<T>): Measure<T> = Measure(function, over, of, by, scale, where)

    /**
     * A sum, sum of fields or average rounded to this many decimal places, as a `BigDecimal`.
     *
     * @throws InvalidRequestException for another function
     */
    fun withScale(decimals: Int): Measure<T> {
        if (function != Function.SUM && function != Function.SUM_OF && function != Function.AVG) {
            throw InvalidRequestException("aggregate: only a sum or an average takes a scale, not $function")
        }
        return Measure(function, over, of, by, decimals, where)
    }

    companion object {
        private fun <T> of(function: Function, over: Source<T>?, by: Source<T>? = null) =
            Measure(function, over, emptyList(), by, null, null)

        /** `count(*)`: the rows of the group. */
        fun <T> count(): Measure<T> = of(Function.COUNT, null)

        /** `count(DISTINCT x)`: the distinct non-null values of the field in the group. */
        fun <T> countDistinct(field: String): Measure<T> = of(Function.COUNT_DISTINCT, Source.of(field))

        /** `count(DISTINCT x)` over an expression of the table. */
        fun <T> countDistinct(expression: JsonExpression<T>): Measure<T> =
            of(Function.COUNT_DISTINCT, Source.of(expression))

        /** `sum(x)` of the field. */
        fun <T> sum(field: String): Measure<T> = of(Function.SUM, Source.of(field))

        /** `sum(x)` over an expression of the table. */
        fun <T> sum(expression: JsonExpression<T>): Measure<T> = of(Function.SUM, Source.of(expression))

        /**
         * `sum(coalesce(x, 0) + coalesce(y, 0))` over the rows with a value in any of the fields.
         *
         * @throws InvalidRequestException with no field
         */
        fun <T> sumOf(vararg fields: String): Measure<T> = sumOf(fields.map { Source.of<T>(it) })

        /** [sumOf] over expressions of the table. */
        fun <T> sumOf(vararg expressions: JsonExpression<T>): Measure<T> = sumOf(expressions.map { Source.of(it) })

        private fun <T> sumOf(sources: List<Source<T>>): Measure<T> {
            if (sources.isEmpty()) throw InvalidRequestException("aggregate: sumOf needs at least one field")
            return Measure(Function.SUM_OF, null, sources, null, null, null)
        }

        /** `avg(x)` of the field, as a `Double`. */
        fun <T> avg(field: String): Measure<T> = of(Function.AVG, Source.of(field))

        /** `avg(x)` over an expression of the table. */
        fun <T> avg(expression: JsonExpression<T>): Measure<T> = of(Function.AVG, Source.of(expression))

        /** `min(x)` of the field, read as the field reads. */
        fun <T> min(field: String): Measure<T> = of(Function.MIN, Source.of(field))

        /** `min(x)` over an expression of the table. */
        fun <T> min(expression: JsonExpression<T>): Measure<T> = of(Function.MIN, Source.of(expression))

        /** `max(x)` of the field, read as the field reads. */
        fun <T> max(field: String): Measure<T> = of(Function.MAX, Source.of(field))

        /** `max(x)` over an expression of the table. */
        fun <T> max(expression: JsonExpression<T>): Measure<T> = of(Function.MAX, Source.of(expression))

        /** The value of [field] in the row with the lowest [by], read as the field reads. */
        fun <T> first(field: String, by: String): Measure<T> = of(Function.FIRST, Source.of(field), Source.of(by))

        /** [first] over expressions of the table. */
        fun <T> first(expression: JsonExpression<T>, by: JsonExpression<T>): Measure<T> =
            of(Function.FIRST, Source.of(expression), Source.of(by))

        /** The value of [field] in the row with the highest [by], read as the field reads. */
        fun <T> last(field: String, by: String): Measure<T> = of(Function.LAST, Source.of(field), Source.of(by))

        /** [last] over expressions of the table. */
        fun <T> last(expression: JsonExpression<T>, by: JsonExpression<T>): Measure<T> =
            of(Function.LAST, Source.of(expression), Source.of(by))
    }
}
