package br.com.wdc.framework.jooq

import java.util.Objects
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.QueryPart
import org.jooq.Table
import org.jooq.impl.DSL

/**
 * The columns of one `update(newBean, oldBean, projection)`, each set only when its field changed, and the `UPDATE`
 * they make, which goes out only when one was set.
 *
 * A field changed when the [projection] marks it (a non-null value there) and, when there is an [oldBean], its new
 * value differs from the old one (an array by content). Without [oldBean], every field the projection marks is written,
 * even a `null`, which clears the column: a repository that takes neither a projection nor an old state passes the
 * empty entity as [oldBean], so that only the fields with a value go in, as in an insert. [NewColumns] is its sibling,
 * the list of an insert's columns.
 *
 * A repository's update is the list of its columns, one call each, with no `if` per column and no flag of its own:
 *
 * ```kotlin
 * val columns = ChangedColumns(dsl(), EN_PRODUCT, newBean, base, prj)
 * columns.set(EN_PRODUCT.NAME, Product::name)
 * columns.set(EN_PRODUCT.PRICE, Product::price) { it?.let(DataGuard::decimal) }
 * val imageChanged = columns.set(EN_PRODUCT.IMAGE, Product::image) { it?.takeIf(ByteArray::isNotEmpty) }
 * val updated = columns.execute(EN_PRODUCT.ID.eq(id)) // false, and no UPDATE, when no column was set
 * ```
 *
 * A field may be any function of the entity, a value derived from it too (the id of a related entity): it is read
 * from the projection, the new bean and the old one alike. A conversion runs only for a column that is set, and gets
 * a `null` too: it may give the column's own value for none (`{ it ?: "" }` for a text that is never null). So a check
 * the conversion makes checks what is written. [setIf] leaves the column as it is for a value its predicate refuses, and
 * [setIfNotNull], its common case, for a `null`. Each `set`
 * answers whether it set its column, for what the update does after it (a cache dropped, the sessions ended);
 * [changed] asks the same of a field no column holds.
 *
 * An entity has no `equals`, so a relation compared as it is has changed every time it is read again. Compare what the
 * update writes: the ids, in an association (`columns.changed { it.authors?.map(Author::id) }`), and the values, in a
 * list the entity owns (`{ it.items?.map { item -> item.productId to item.amount } }`), where the same item may have
 * new ones.
 *
 * A value is bound with its column's type, a day or a wall-clock time as it is ([Zoneless]) even when the column was
 * declared with jOOQ's own types, and a moment or a time of day cut at the digits its column keeps ([DataGuard.cut]):
 * `23:59:59.7` set in a `TIMESTAMP(0)` is written `23:59:59`, never rounded into the next day; bytes bind
 * through their column's binding ([Binary]). An expression is set apart, by [putExpression], so no value is taken for one. The
 * statement goes through the `DSLContext`'s listeners like any other, the [DataGuard] among them.
 *
 * @param E the entity
 */
class ChangedColumns<E : Any>(
    private val dsl: DSLContext,
    private val table: Table<*>,
    private val newBean: E,
    private val oldBean: E?,
    private val projection: E,
) {

    private val values = LinkedHashMap<Field<*>, Any?>()

    /** Whether no column is set: the update would change nothing, and [execute] sends nothing. */
    val isEmpty: Boolean get() = values.isEmpty()

    /** Whether [field] changed: the projection marks it and, when there is an old state, its value differs. */
    fun changed(field: (E) -> Any?): Boolean =
        field(projection) != null && (oldBean == null || !sameValue(field(newBean), field(oldBean)))

    /** Sets [column] to the field's new value when the field changed; answers whether it did. */
    fun <V> set(column: Field<V>, field: (E) -> V): Boolean {
        if (!changed(field)) return false
        values[column] = bound(column, field(newBean))
        return true
    }

    /**
     * Sets [column] to the field's new value made by [convert] when the field changed; answers whether it did.
     * [convert] runs only then, and gets a `null` too: it may give the column's own value for none.
     */
    fun <V, C> set(column: Field<C>, field: (E) -> V, convert: (V) -> C): Boolean {
        if (!changed(field)) return false
        values[column] = bound(column, convert(field(newBean)))
        return true
    }

    /**
     * Sets [column] to the field's new value when the field changed and [accepts] takes the value (a required column,
     * never written empty): a value it refuses leaves the column as it is; answers whether it set it.
     */
    fun <V> setIf(column: Field<V>, field: (E) -> V, accepts: (V) -> Boolean): Boolean =
        setIf(column, field, accepts) { it }

    /**
     * Sets [column] to the field's new value made by [convert] when the field changed and [accepts] takes the value;
     * answers whether it set it. [convert] runs only then.
     */
    fun <V, C> setIf(column: Field<C>, field: (E) -> V, accepts: (V) -> Boolean, convert: (V) -> C): Boolean {
        if (!changed(field)) return false
        val value = field(newBean)
        if (!accepts(value)) return false
        values[column] = bound(column, convert(value))
        return true
    }

    /**
     * Sets [column] to the field's new value when the field changed and has a value: a `null` leaves the column as it
     * is (a required one, never cleared by an update); answers whether it set it. The common case of [setIf].
     */
    fun <V : Any> setIfNotNull(column: Field<V?>, field: (E) -> V?): Boolean = setIfNotNull(column, field) { it }

    /**
     * Sets [column] to the field's new value made by [convert] when the field changed and has a value: a `null` leaves
     * the column as it is; answers whether it set it. [convert] runs only then. The common case of [setIf].
     */
    fun <V : Any, C> setIfNotNull(column: Field<C?>, field: (E) -> V?, convert: (V) -> C?): Boolean =
        setIf(column, field, { it != null }) { value -> convert(checkNotNull(value)) }

    /**
     * Sets the columns [columns] makes from the field's new value (one value written in more than one column) when the
     * field changed; answers whether it did. Each is a value, as [put] sets it.
     */
    fun <V> setAll(field: (E) -> V, columns: (V) -> Map<out Field<*>, Any?>): Boolean {
        if (!changed(field)) return false
        @Suppress("UNCHECKED_CAST")
        columns(field(newBean)).forEach { (column, value) -> values[column] = bound(column as Field<Any?>, value) }
        return true
    }

    /**
     * Sets [column] to [value], for a rule of the repository's own (one reading several fields): a value, even a
     * `null`, never an expression.
     */
    fun <C> put(column: Field<C>, value: C) {
        values[column] = bound(column, value)
    }

    /**
     * Sets [column] to the expression [value] (`COPIES.plus(10)`, a subquery), for a rule of the repository's own; a
     * name of its own, so that no value of an untyped column is taken for an expression.
     */
    fun <C> putExpression(column: Field<C>, value: Field<C>) {
        values[column] = value
    }

    /**
     * Runs the `UPDATE` of the columns set over the rows [where] picks, and answers whether it changed one; with no
     * column set it runs nothing and answers `false`.
     */
    fun execute(where: Condition): Boolean {
        if (values.isEmpty()) return false
        return dsl.update(table).set(values).where(where).execute() > 0
    }

    /**
     * [value] as a bind value of [column]: cut at the digits the column keeps ([DataGuard.cut]), a day or a
     * wall-clock time bound as it is ([Zoneless]). A part of a query (an expression, a subquery, even a bind value
     * made with `DSL.val`) is refused: a list of columns gives a column a value, and its expression goes by
     * [putExpression].
     */
    private fun <C> bound(column: Field<C>, value: C): Field<C> {
        require(value !is QueryPart) { "${column.name} is given an expression: a column's expression goes by putExpression" }
        return DSL.`val`(DataGuard.cut(value, column), Zoneless.of(column))
    }

    /**
     * Equality of two field values; an array of any type (bytes of an image, a list of codes) by content, nested ones
     * too — two arrays are never equal otherwise.
     */
    private fun sameValue(a: Any?, b: Any?): Boolean = Objects.deepEquals(a, b)
}
