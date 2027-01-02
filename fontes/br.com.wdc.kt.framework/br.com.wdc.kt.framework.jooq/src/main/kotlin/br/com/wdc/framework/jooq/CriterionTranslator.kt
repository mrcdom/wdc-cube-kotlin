package br.com.wdc.framework.jooq

import br.com.wdc.framework.domain.criteria.Criterion
import br.com.wdc.framework.domain.criteria.Operator
import br.com.wdc.framework.domain.criteria.TextCriterion
import br.com.wdc.framework.domain.criteria.Words
import br.com.wdc.framework.domain.exception.InvalidRequestException
import org.jooq.Condition
import org.jooq.Field
import org.jooq.SQLDialect
import org.jooq.Table
import org.jooq.TableField
import org.jooq.impl.CustomCondition
import org.jooq.impl.DSL

/**
 * Translates a criterion field into a jOOQ condition — the **only** criterion → SQL translation.
 *
 * What stays per entity is only what it knows and the framework does not: which column matches each field and,
 * when the domain type differs from the column's, how to convert the value.
 *
 * **An unset field returns `null`** and stays out of the query; an entirely empty criterion results in
 * `noCondition()` — never a false condition, which would turn "no filter" into "no results".
 */
object CriterionTranslator {

    /** Condition of a field whose value goes to the database as is. */
    fun <V : Any> translate(column: Field<out V?>, criterion: Criterion<*, V>?): Condition? =
        translateWith(column, criterion, null)

    /**
     * Condition of a field whose value must be converted before reaching the column. The converter applies
     * equally to `eq`, `between` and `isIn`.
     *
     * @param A value type in the domain — `Instant`, `Double`
     * @param B column type — `LocalDateTime`, `BigDecimal`
     */
    fun <A : Any, B : Any> translate(column: Field<out B?>, criterion: Criterion<*, A>?, converter: (A) -> B): Condition? =
        translateWith(column, criterion, converter)

    /**
     * Condition of a field that applies to **several** columns: matches the row where any of them satisfies the
     * whole field (each column gets all of the field's predicates; between columns, `OR`). It is the search for a
     * term in several fields — name, company name, document — without the criterion needing one field per column.
     *
     * An unset field, or a list without columns, returns `null`, like [translate].
     */
    fun <V : Any> translateAny(columns: List<Field<out V?>>, criterion: Criterion<*, V>?): Condition? {
        val ofColumns = columns.mapNotNull { translate(it, criterion) }
        return when {
            ofColumns.isEmpty() -> null
            ofColumns.size == 1 -> ofColumns[0]
            else -> DSL.or(ofColumns)
        }
    }

    /**
     * Condition of a field over the given table, not over the one that declared the column — serves the
     * correlated subquery, where the table instance has its own alias.
     */
    fun <V : Any> translate(table: Table<*>, column: TableField<*, out V?>, criterion: Criterion<*, V>?): Condition? {
        if (criterion == null || !criterion.isSet()) return null
        return translateWith(column(table, column), criterion, null)
    }

    /** Like the previous one, for a field that needs conversion. */
    fun <A : Any, B : Any> translate(
        table: Table<*>,
        column: TableField<*, out B?>,
        criterion: Criterion<*, A>?,
        converter: (A) -> B,
    ): Condition? {
        if (criterion == null || !criterion.isSet()) return null
        return translateWith(column(table, column), criterion, converter)
    }

    /**
     * The column, resolved in [table].
     *
     * **Refuses when it does not exist, instead of ignoring the filter.** Returning `noCondition()` there would
     * hand back the whole set as if the filter had been applied.
     */
    fun <V> column(table: Table<*>, column: TableField<*, V>): Field<V> =
        table.field(column) ?: throw IllegalArgumentException("column ${column.name} does not exist in ${table.name}")

    /**
     * Condition of the alternative groups (`Criteria.anyOf`): at least one of them has to hold — an `OR` of the groups,
     * each one the `AND` of its own fields, joined by the caller with the `AND` of the outer criteria.
     *
     * Each group is translated by the same [apply] that translates the outer criteria, so a group has every operator,
     * and groups of its own. **A group that translates to no condition holds for every row**, and makes the whole
     * alternative hold: the result is then `null`, as for a field that is not set. Skipping that group instead would
     * turn "or anything" into "only the other groups".
     *
     * @return `null` when there are no groups, or when one of them does not filter
     */
    fun <C> anyOf(groups: List<C>?, apply: (C) -> Condition?): Condition? {
        if (groups.isNullOrEmpty()) return null
        val alternatives = ArrayList<Condition>(groups.size)
        for (group in groups) {
            val c = apply(group)
            if (c == null || c == DSL.noCondition()) return null
            alternatives.add(c)
        }
        return if (alternatives.size == 1) alternatives[0] else DSL.or(alternatives)
    }

    /** Joins the remaining conditions; an empty list (or only `null`s) returns `noCondition()`. */
    fun and(conditions: List<Condition?>): Condition {
        val useful = conditions.filterNotNull()
        return if (useful.isEmpty()) DSL.noCondition() else DSL.and(useful)
    }

    private fun <A : Any> translateWith(column: Field<*>, criterion: Criterion<*, A>?, converter: ((A) -> Any)?): Condition? {
        if (criterion == null || !criterion.isSet()) {
            return null
        }
        @Suppress("UNCHECKED_CAST")
        val target = column as Field<Any?>
        val ofField = criterion.predicates.mapNotNull { condition(target, it, converter) }
        return when {
            ofField.isEmpty() -> null
            ofField.size == 1 -> ofField[0]
            // AND by default — it is what makes ge(start) with le(end) mean a range, and ne(1) with ne(2) exclude
            // both. It only becomes OR when the field was marked with or(), and the disjunction stays within the field.
            criterion.disjunctive -> DSL.or(ofField)
            else -> DSL.and(ofField)
        }
    }

    private fun <A : Any> condition(field: Field<Any?>, predicate: Criterion.Predicate<A>, converter: ((A) -> Any)?): Condition? {
        // a day or a wall-clock time bound as it is (Zoneless): jOOQ's own binding passes it through the JVM's zone
        val column = Zoneless.of(field)
        val op = predicate.operator
        if (op == Operator.IS_NULL) return column.isNull
        if (op == Operator.IS_NOT_NULL) return column.isNotNull

        val values: List<Any?> =
            predicate.values.map { v -> if (v == null || converter == null) v else converter(v) }
        // Operator and values disagree: refuse. Ignoring it would drop the predicate from the SQL with the field still
        // counting as a given filter, and a delete "with criterion" would wipe the table. From the wire, Criterion.restore already refuses.
        require(op.accepts(values.size)) { "criterion: $op does not accept ${values.size} value(s)" }
        return when (op) {
            // a null operand is "has no value": `= NULL` and `<> NULL` are never true, and would match no row at all
            Operator.EQ -> if (values[0] == null) column.isNull else column.eq(values[0])
            Operator.NE -> if (values[0] == null) column.isNotNull else column.ne(values[0])
            Operator.GT -> column.gt(compared(op, values[0]))
            Operator.GE -> column.ge(compared(op, values[0]))
            Operator.LT -> column.lt(compared(op, values[0]))
            Operator.LE -> column.le(compared(op, values[0]))
            // like/ilike are only offered on TextCriterion, which whoever declares the field picks by the column type
            // The escape is declared: it is what containing/startingWith use, and some databases have no default escape.
            Operator.LIKE -> column.like(pattern(op, values[0]), TextCriterion.ESCAPE)
            Operator.ILIKE -> column.likeIgnoreCase(pattern(op, values[0]), TextCriterion.ESCAPE)
            // both sides folded by wdc_fold: the column side is the expression of FoldedText.foldIndex, so a trigram
            // index can serve the condition
            Operator.FLIKE ->
                folded(textual(column)).like(folded(DSL.`val`(pattern(op, values[0]))), TextCriterion.ESCAPE)
            Operator.WORDS -> words(textual(column), words(op, values[0]))
            Operator.BETWEEN -> column.between(compared(op, values[0]), compared(op, values[1]))
            Operator.IN -> membership(column, values)
            Operator.IS_NULL, Operator.IS_NOT_NULL -> null
        }
    }

    /** The text without accents and in lower case, by `wdc_fold` (`FoldedText`). */
    fun folded(text: Field<out String?>): Field<String> = DSL.field("wdc_fold({0})", String::class.java, text)

    @Suppress("UNCHECKED_CAST")
    private fun textual(column: Field<*>): Field<String?> = column as Field<String?>

    /**
     * Each word of [query] starts some word of the column ([Words]): on PostgreSQL the words' text search,
     * `wdc_words(column) @@ wdc_words_query(?)`, which an index of `FoldedText.wordsIndex` is meant to serve;
     * elsewhere `wdc_words_match(column, ?)`, the rule itself. A query whose every word has [Words.MAX_WORD] characters or more
     * asks for no word, and matches no row.
     */
    private fun words(column: Field<String?>, query: String): Condition {
        if (Words.split(query).isEmpty()) return DSL.falseCondition()
        val asked = DSL.`val`(query)
        return CustomCondition.of { ctx ->
            val postgres = ctx.family() == SQLDialect.POSTGRES
            ctx.visit(
                if (postgres) DSL.condition("wdc_words({0}) @@ wdc_words_query({1})", column, asked)
                else DSL.condition("wdc_words_match({0}, {1})", column, asked)
            )
        }
    }

    /** The text of a `WORDS`: one with a word in it, or a refusal (400). Criterion.restore refuses first. */
    private fun words(op: Operator, value: Any?): String {
        val text = value as? String ?: throw InvalidRequestException("criterion: $op only applies to text")
        if (!Words.hasWord(text)) throw InvalidRequestException("criterion: $op needs a text with a word in it")
        return text
    }

    /**
     * A value compared by order: nothing is not before or after anything, so a `null` is refused (400) rather than
     * matching no row. Criterion.restore refuses it first, from the wire.
     */
    private fun compared(op: Operator, value: Any?): Any =
        value ?: throw InvalidRequestException("criterion: $op needs a value")

    /** The pattern of a `LIKE`: text, or a refusal (400) — a cast failure here was a 500. Criterion.restore refuses first. */
    private fun pattern(op: Operator, value: Any?): String {
        val pattern = value as? String ?: throw InvalidRequestException("criterion: $op only applies to text")
        if (endsInEscape(pattern)) {
            throw InvalidRequestException("criterion: a $op pattern ends with an escape that escapes nothing")
        }
        return pattern
    }

    /**
     * Whether the pattern ends with an escape that escapes nothing. The databases disagree about it — PostgreSQL fails
     * the statement, H2 matches no row —, so it is refused here, the same for both.
     */
    private fun endsInEscape(pattern: String): Boolean {
        var i = 0
        while (i < pattern.length) {
            if (pattern[i] == TextCriterion.ESCAPE) {
                if (i == pattern.length - 1) return true
                i++ // the escaped character, whatever it is
            }
            i++
        }
        return false
    }

    /**
     * `IN`, with a null among the values meaning "or has no value": inside the list SQL would compare it with `=`,
     * which is never true, and the rows without a value would silently stay out.
     */
    private fun membership(column: Field<Any?>, values: List<Any?>): Condition {
        // empty set: nothing belongs. Explicit false condition, because jOOQ varies by dialect with `in()`
        if (values.isEmpty()) return DSL.falseCondition()
        val present = values.filterNotNull()
        return when {
            present.size == values.size -> column.`in`(present)
            present.isEmpty() -> column.isNull
            else -> DSL.or(column.`in`(present), column.isNull)
        }
    }
}
