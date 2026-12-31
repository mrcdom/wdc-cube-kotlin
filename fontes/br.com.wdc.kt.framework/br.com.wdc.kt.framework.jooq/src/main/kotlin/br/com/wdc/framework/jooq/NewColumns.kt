package br.com.wdc.framework.jooq

import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.InsertSetMoreStep
import org.jooq.QueryPart
import org.jooq.Table
import org.jooq.impl.DSL

/**
 * The columns of one `insert(bean, projection)`: each field the [projection] marks (a non-null value there; without a
 * projection, every field) and the [bean] gives a value. A field left out leaves its column to its default (`DEFAULT`,
 * or `NULL` when it has none). The sibling of [ChangedColumns], which lists an update's columns.
 *
 * A repository's insert is the list of its columns, one call each, with no `if` per column, in a chain:
 *
 * ```kotlin
 * val inserted = NewColumns(dsl(), EN_PRODUCT, product, projection)
 *     .put(EN_PRODUCT.ID, product.id)
 *     .set(EN_PRODUCT.NAME, Product::name)
 *     .set(EN_PRODUCT.PRICE, Product::price) { it?.let(DataGuard::decimal) }
 *     .insert()
 *     .returning(EN_PRODUCT.PRICE)
 *     .fetchOne()
 * ```
 *
 * A field may be any function of the entity, a value derived from it too (the id of a related entity,
 * `{ it.user?.id }`): it is read from the projection and from the bean alike, as in [ChangedColumns]. Applied to a
 * projection, such a getter gives the marker of the related key when the relation marks its key, and `null` when it
 * does not, so the projection still picks the column. A conversion runs for each field the projection marks (every
 * field, with no projection) and gets a `null` too, as in [ChangedColumns]: it may give a required column its value
 * for none (`{ it ?: "" }`), and a `null` it gives leaves the column out. So a line of a repository's update reads and
 * works the same in its insert, and a `set` with no conversion writes only a value. [put] and [putExpression] are the
 * repository's own (the key, a value from outside the bean): the projection does not pick them. [setNull] writes
 * `NULL` into a column that has a default.
 *
 * A value is bound with its column's type, a day or a wall-clock time as it is ([Zoneless]) even when the column was
 * declared with jOOQ's own types, and a moment or a time of day cut at the digits its column keeps ([DataGuard.cut]):
 * `23:59:59.7` written in a `TIMESTAMP(0)` is `23:59:59`, never rounded into the next day; bytes bind through their
 * column's binding ([Binary]). The statement goes through the `DSLContext`'s listeners like any other, the [DataGuard]
 * among them.
 *
 * @param E the entity
 */
class NewColumns<E : Any>(
    private val dsl: DSLContext,
    private val table: Table<*>,
    private val bean: E,
    private val projection: E?,
) {

    private val values = LinkedHashMap<Field<*>, Field<*>>()

    /** Whether the projection marks [field], or there is none: a conversion of it runs, a `null` included. */
    fun marks(field: (E) -> Any?): Boolean = projection == null || field(projection) != null

    /** Whether [field] goes in as it is: the projection marks it (or there is none), and the bean gives a value. */
    fun carries(field: (E) -> Any?): Boolean = marks(field) && field(bean) != null

    /** Writes the field's value into [column] when the projection marks the field and the bean gives a value. */
    fun <V> set(column: Field<V>, field: (E) -> V): NewColumns<E> = set(column, field) { it }

    /**
     * Writes the field's value made by [convert] into [column] when the projection marks the field (or there is none).
     * [convert] runs only then, and gets a `null` too, as in [ChangedColumns]; a `null` it gives leaves the column out.
     */
    fun <V, C> set(column: Field<C>, field: (E) -> V, convert: (V) -> C): NewColumns<E> {
        if (marks(field)) put(column, convert(field(bean)))
        return this
    }

    /**
     * Writes the columns [columns] makes from the field's value (one value written in more than one column) when the
     * projection marks the field (or there is none). [columns] gets a `null` too, as in [ChangedColumns]; each column
     * is a value, as [put] writes it, and one given `null` is left out.
     */
    fun <V> setAll(field: (E) -> V, columns: (V) -> Map<out Field<*>, Any?>): NewColumns<E> {
        if (marks(field)) {
            @Suppress("UNCHECKED_CAST")
            columns(field(bean)).forEach { (column, value) -> put(column as Field<Any?>, value) }
        }
        return this
    }

    /**
     * Writes [value] into [column], for a rule of the repository's own (the key, a value from outside the bean, one
     * that reads more than one field): the projection does not pick it, and a `null` leaves the column out. A value,
     * never an expression.
     */
    fun <C> put(column: Field<C>, value: C): NewColumns<E> {
        if (value != null) values[column] = bound(column, value)
        return this
    }

    /**
     * Writes the expression [value] into [column] (a subquery, `DSL.currentLocalDateTime()`), for a rule of the
     * repository's own; a name of its own, so that no value of an untyped column is taken for an expression.
     */
    fun <C> putExpression(column: Field<C>, value: Field<C>): NewColumns<E> {
        values[column] = value
        return this
    }

    /** Writes `NULL` into [column], which a field left out would leave to its default. */
    fun setNull(column: Field<*>): NewColumns<E> {
        @Suppress("UNCHECKED_CAST")
        values[column] = bound(column as Field<Any?>, null)
        return this
    }

    /** The `INSERT` of the columns written, for what follows it: `returning(…)`, `onConflict(…)`. */
    fun insert(): InsertSetMoreStep<*> = dsl.insertInto(table).set(values)

    /** Runs the `INSERT`, and answers how many rows it wrote. */
    fun execute(): Int = insert().execute()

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
}
