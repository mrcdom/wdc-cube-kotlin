package br.com.wdc.framework.jooq

import br.com.wdc.framework.domain.exception.InvalidRequestException
import java.math.BigDecimal
import java.time.LocalDateTime
import org.jooq.AggregateFilterStep
import org.jooq.Condition
import org.jooq.Field
import org.jooq.Select
import org.jooq.SortField
import org.jooq.Table
import org.jooq.conf.SettingsTools
import org.jooq.conf.StatementType
import org.jooq.impl.DSL
import org.jooq.impl.SQLDataType

/** The statement of [JsonQuery.aggregate]: the keys, the measures, the order and the limits of an [AggregateSpec]. */
internal object Aggregates {

    // the statement's own names, under the prefix no key or measure takes
    private const val GROUPED = AggregateSpec.RESERVED_PREFIX + "g"
    private const val RANKED = AggregateSpec.RESERVED_PREFIX + "r"
    private const val RANK = AggregateSpec.RESERVED_PREFIX + "n"

    /**
     * Runs [spec] over [table], read in [ctx].
     *
     * @param sourceOf the expression of a field of the mapping, by name, or of an expression of its table
     */
    fun <T : Table<*>> run(
        spec: AggregateSpec<T>,
        ctx: QueryContext,
        table: T,
        sourceOf: (Measure.Source<T>, T, QueryContext) -> Field<*>,
    ): List<AggregateRow> {
        val groups = LinkedHashMap<String, Field<*>>()
        spec.groups.forEach { (name, source) -> groups[name] = sourceOf(source, table, ctx) }
        val all = LinkedHashMap<String, Field<*>>(groups)
        spec.measures.forEach { (name, measure) -> all[name] = measureOf(measure, table, ctx, sourceOf) }
        if (all.isEmpty()) throw InvalidRequestException("aggregate: nothing to select")

        // the order asked for, then the group keys it does not name: a total order
        val total = ArrayList(spec.orderBy)
        for (order in total) {
            if (order.by !in all) {
                throw InvalidRequestException(
                    "aggregate: cannot order by ${order.by}, which is neither a group key nor a measure"
                )
            }
        }
        for (name in groups.keys) {
            if (total.none { it.by == name }) total.add(AggregateSpec.Order(name, false))
        }
        val per = spec.perKeys()
        val names = all.keys.toList()

        // a key with parameters (a CASE of ranges) goes with its values written in: with parameters, the key written
        // in the GROUP BY would be another expression than the one of the SELECT. The settings are a copy: those of
        // the application's DSLContext stay as they are.
        val base = ctx.dsl()
        val dsl = if (groups.values.any { base.extractBindValues(it).isNotEmpty() }) {
            val settings = SettingsTools.clone(base.settings()).withStatementType(StatementType.STATIC_STATEMENT)
            DSL.using(base.configuration().derive(settings))
        } else {
            base
        }

        // a wall-clock time read as it is (WallClock): jOOQ's own reading passes it through the JVM's zone
        val query = dsl.select(all.map { (name, field) -> wallClock(field).`as`(name) }).from(table).query
        ctx.attachJoins(query, table)
        spec.where?.invoke(table, ctx)?.let(query::addConditions)
        query.addGroupBy(groups.values)
        spec.having?.let { query.addHaving(it(java.util.Collections.unmodifiableMap(all))) }

        val statement: Select<*>
        if (per.isEmpty()) {
            total.forEach { query.addOrderBy(sortOf(all.getValue(it.by), it.desc)) }
            spec.limit?.let { query.addLimit(it) }
            statement = query
        } else {
            // the groups numbered within the per keys, in the order, over the grouped rows, then cut
            val grouped = query.asTable(GROUPED)
            val within = total.map { sortOf(grouped.field(it.by)!!, it.desc) }
            val partition = per.map { grouped.field(it)!! }
            val ranked = dsl.select(*grouped.fields())
                .select(DSL.rowNumber().over(DSL.partitionBy(partition).orderBy(within)).`as`(RANK))
                .from(grouped)
                .asTable(RANKED)
            statement = dsl.select(names.map { ranked.field(it)!! })
                .from(ranked)
                .where(ranked.field(RANK, Int::class.java)!!.le(spec.limit!!))
                .orderBy(total.map { sortOf(ranked.field(it.by)!!, it.desc) })
        }
        ctx.checkJoins()

        return statement.fetch().map { rec ->
            val values = LinkedHashMap<String, Any?>()
            names.forEachIndexed { i, name -> values[name] = rec.get(i, all.getValue(name).type) }
            AggregateRow(values)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun wallClock(field: Field<*>): Field<*> =
        if (field.type == LocalDateTime::class.java) (field as Field<LocalDateTime>).coerce(WallClock.TYPE) else field

    /** Ascending with the nulls last, descending with the nulls first: the same on every database. */
    private fun sortOf(field: Field<*>, desc: Boolean): SortField<*> =
        if (desc) field.desc().nullsFirst() else field.asc().nullsLast()

    private fun whole(type: Class<*>): Boolean =
        type == Int::class.javaObjectType || type == Long::class.javaObjectType ||
            type == Short::class.javaObjectType || type == Byte::class.javaObjectType

    /** The SQL of a measure, typed as its value reads. */
    @Suppress("UNCHECKED_CAST")
    private fun <T : Table<*>> measureOf(
        measure: Measure<T>,
        table: T,
        ctx: QueryContext,
        sourceOf: (Measure.Source<T>, T, QueryContext) -> Field<*>,
    ): Field<*> {
        val filter = measure.where?.invoke(table, ctx)
        val over = measure.over?.let { sourceOf(it, table, ctx) }
        return when (measure.function) {
            Measure.Function.COUNT -> filtered(DSL.count(), filter).coerce(Long::class.javaObjectType)
            Measure.Function.COUNT_DISTINCT ->
                filtered(DSL.countDistinct(over!!), filter).coerce(Long::class.javaObjectType)
            Measure.Function.SUM -> {
                val type = over!!.type
                val sum = filtered(DSL.sum(over as Field<out Number>), filter)
                val kind = when {
                    BigDecimal::class.java.isAssignableFrom(type) -> BigDecimal::class.java
                    whole(type) -> Long::class.javaObjectType
                    else -> Double::class.javaObjectType
                }
                rounded(measure, sum, kind)
            }
            Measure.Function.SUM_OF -> {
                val fields = measure.of.map { sourceOf(it, table, ctx) }
                var totalOf: Field<BigDecimal>? = null
                var some: Condition? = null
                for (f in fields) {
                    val asDecimal = f.cast(BigDecimal::class.java)
                    val term = DSL.coalesce(asDecimal, *arrayOf<Field<*>>(DSL.inline(BigDecimal.ZERO)))
                    totalOf = totalOf?.plus(term) ?: term
                    some = some?.or(f.isNotNull) ?: f.isNotNull
                }
                val where = if (filter == null) some!! else DSL.and(some, filter)
                val kind = when {
                    fields.any { BigDecimal::class.java.isAssignableFrom(it.type) } -> BigDecimal::class.java
                    fields.all { whole(it.type) } -> Long::class.javaObjectType
                    else -> Double::class.javaObjectType
                }
                rounded(measure, DSL.sum(totalOf).filterWhere(where), kind)
            }
            // over whole numbers as decimals: some databases answer the average of integers as an integer
            Measure.Function.AVG -> {
                val value = if (whole(over!!.type)) exact(over, 0) else over as Field<out Number>
                rounded(measure, filtered(DSL.avg(value), filter), Double::class.javaObjectType)
            }
            Measure.Function.MIN -> filtered(DSL.min(over as Field<Any?>), filter).coerce(over.type as Class<Any?>)
            Measure.Function.MAX -> filtered(DSL.max(over as Field<Any?>), filter).coerce(over.type as Class<Any?>)
            Measure.Function.FIRST, Measure.Function.LAST -> {
                // the value of the row with the lowest (highest) by; the rows without one aside
                val by = sourceOf(measure.by!!, table, ctx)
                val present = by.isNotNull
                val where = if (filter == null) present else DSL.and(present, filter)
                val sort = if (measure.function == Measure.Function.FIRST) by.asc() else by.desc()
                val values = DSL.arrayAgg(over as Field<Any?>).orderBy(sort).filterWhere(where)
                DSL.arrayGet(values as Field<Array<Any?>>, 1).coerce(over.type as Class<Any?>)
            }
        }
    }

    private fun <X> filtered(function: AggregateFilterStep<X>, filter: Condition?): Field<X> =
        if (filter == null) function else function.filterWhere(filter)

    /** A sum or an average as it reads, or rounded to the measure's scale (`round(x::numeric, n)`). */
    private fun rounded(measure: Measure<*>, value: Field<*>, kind: Class<*>): Field<*> {
        val scale = measure.scale ?: return value.coerce(kind)
        return DSL.round(exact(value, scale), scale)
    }

    /**
     * The value as a decimal with room for its places: a `DECIMAL` with no scale is a whole number on some databases,
     * and would round before the measure's own rounding.
     */
    private fun exact(value: Field<*>, scale: Int): Field<BigDecimal> =
        value.cast(SQLDataType.DECIMAL(38, maxOf(10, scale)))
}
