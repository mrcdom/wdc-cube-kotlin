package br.com.wdc.framework.jooq

import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Table

/**
 * The columns of one `update(newBean, oldBean, projection)`, each set only when its field changed, and the `UPDATE`
 * they make, which goes out only when one was set.
 *
 * A field changed when the [projection] marks it (a non-null value there) and, when there is an [oldBean], its new
 * value differs from the old one (bytes by content). Without [oldBean], every field the projection marks is written,
 * even a `null`, which clears the column: a repository that takes neither a projection nor an old state passes the
 * empty entity as [oldBean], so that only the fields with a value go in, as in an insert.
 *
 * A repository's update is the list of its columns, one call each, with no `if` per column and no flag of its own:
 *
 * ```kotlin
 * val columns = ChangedColumns(dsl(), EN_PRODUCT, newBean, base, prj)
 * columns.set(EN_PRODUCT.NAME, Product::name)
 * columns.set(EN_PRODUCT.PRICE, Product::price, DataGuard::decimal)
 * val imageChanged = columns.set(EN_PRODUCT.IMAGE, Product::image) { it.takeIf(ByteArray::isNotEmpty) }
 * val updated = columns.execute(EN_PRODUCT.ID.eq(id)) // false, and no UPDATE, when no column was set
 * ```
 *
 * A field may be any function of the entity, a value derived from it too (the id of a related entity): it is read
 * from the projection, the new bean and the old one alike. A conversion runs only for a column that is set, and only
 * on a value: a `null` is written as `null`. So a check the conversion makes checks what is written. Each `set`
 * answers whether it set its column, for what the update does after it (a cache dropped, the sessions ended);
 * [changed] asks the same of a field no column holds.
 *
 * The statement goes through the `DSLContext`'s listeners like any other, the [DataGuard] among them.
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
        values[column] = field(newBean)
        return true
    }

    /**
     * Sets [column] to the field's new value made by [convert] when the field changed; answers whether it did.
     * [convert] runs only then, and only on a value: a `null` is written as `null`.
     */
    fun <V : Any, C> set(column: Field<C?>, field: (E) -> V?, convert: (V) -> C?): Boolean {
        if (!changed(field)) return false
        values[column] = field(newBean)?.let(convert)
        return true
    }

    /**
     * Sets [column] to the field's new value when the field changed and has a value: a `null` leaves the column as it
     * is (a required one, never cleared by an update); answers whether it set it.
     */
    fun <V : Any> setIfNotNull(column: Field<V?>, field: (E) -> V?): Boolean = setIfNotNull(column, field) { it }

    /**
     * Sets [column] to the field's new value made by [convert] when the field changed and has a value: a `null` leaves
     * the column as it is; answers whether it set it. [convert] runs only then.
     */
    fun <V : Any, C> setIfNotNull(column: Field<C?>, field: (E) -> V?, convert: (V) -> C?): Boolean {
        if (!changed(field)) return false
        val value = field(newBean) ?: return false
        values[column] = convert(value)
        return true
    }

    /**
     * Sets the columns [columns] makes from the field's new value (one value written in more than one column) when the
     * field changed; answers whether it did. A column's value may be a [Field], an expression.
     */
    fun <V> setAll(field: (E) -> V, columns: (V) -> Map<out Field<*>, Any?>): Boolean {
        if (!changed(field)) return false
        values.putAll(columns(field(newBean)))
        return true
    }

    /** Sets [column] to [value], for a rule of the repository's own (one reading several fields). */
    fun <C> put(column: Field<C>, value: C) {
        values[column] = value
    }

    /** Sets [column] to the expression [value], for a rule of the repository's own (one reading several fields). */
    fun <C> put(column: Field<C>, value: Field<C>) {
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

    /** Equality of two field values; bytes (an image) by content — two arrays are never equal otherwise. */
    private fun sameValue(a: Any?, b: Any?): Boolean =
        if (a is ByteArray && b is ByteArray) a.contentEquals(b) else a == b
}
