package br.com.wdc.framework.jooq

import br.com.wdc.framework.domain.repository.QueryAmbient
import java.util.IdentityHashMap
import kotlin.reflect.KClass
import org.jooq.DSLContext
import org.jooq.JoinType
import org.jooq.SelectQuery
import org.jooq.Table

/**
 * Building context of **one** query: generates unique aliases (root and subqueries do not collide), gives access to
 * the [DSLContext], which is injected — see [JsonQueryBuilder.setDSLContextSupplier] —, to the [QueryAmbient] values
 * the query was asked with, and to the joins on demand ([join]).
 *
 * One context serves the whole statement — the root query and every subselect of it — so no two table instances of
 * the statement share an alias, and every callback of the mapping reads the same ambient.
 *
 * @param ambient the values the query was asked with; `null` when it was asked without
 */
class QueryContext(private val jooq: DSLContext, private val ambient: QueryAmbient? = null) {

    private var uniqueInt = 0

    /** The joins asked for, per join and per alias of the row's table: the joined table. */
    private val joined = IdentityHashMap<JsonJoin<*, *>, MutableMap<String, Table<*>>>()

    /** The select that reads each table (by alias), once it is known: the joins asked for it go to its `FROM`. */
    private val readers = HashMap<String, SelectQuery<*>>()

    /** The joins asked for a table whose select is not known yet, by alias. */
    private val pending = LinkedHashMap<String, MutableList<JsonJoin.Spec<*>>>()

    fun alias(name: String): String = name + nextUniqueInt()

    fun nextUniqueInt(): Int = ++uniqueInt

    fun dsl(): DSLContext = jooq

    // :: The ambient

    /** Whether the query was asked with ambient values. */
    fun hasAmbient(): Boolean = ambient != null

    /**
     * The ambient values the query was asked with.
     *
     * @throws IllegalStateException when the query was asked without them: a mapping that reads them cannot guess
     */
    fun ambient(): QueryAmbient = ambient ?: throw IllegalStateException(
        "the mapping reads the query ambient, and the query was asked without one (withAmbient)"
    )

    /**
     * The ambient values the query was asked with, as the application's own type: `ctx.ambient(CatalogAmbient::class)`.
     *
     * @throws IllegalStateException when the query was asked without them, or with values of another type
     */
    fun <A : QueryAmbient> ambient(type: KClass<A>): A {
        val values = ambient()
        check(type.isInstance(values)) {
            "the mapping reads the query ambient as ${type.qualifiedName}, and the query was asked with " +
                values::class.qualifiedName
        }
        @Suppress("UNCHECKED_CAST")
        return values as A
    }

    // :: Joins on demand

    /**
     * The table the join brings to the given row's table, joined (`LEFT JOIN … ON …`) to the select that reads that
     * table — once, however many times it is asked for. See [JsonJoin].
     *
     * The mapping's selects take the joins (the root's, the slice's, the count's, a collection's, an aggregate's); a
     * statement built by hand takes them with [attachJoins].
     */
    fun <T : Table<*>, J : Table<*>> join(table: T, join: JsonJoin<T, J>): J {
        val byTable = joined.getOrPut(join) { HashMap() }
        val alias = table.name
        @Suppress("UNCHECKED_CAST")
        byTable[alias]?.let { return it as J }
        val spec = join.build(table, this, alias + "_" + join.name)
        byTable[alias] = spec.table
        val reader = readers[alias]
        if (reader != null) {
            reader.addJoin(spec.table, JoinType.LEFT_OUTER_JOIN, spec.on)
        } else {
            pending.getOrPut(alias) { ArrayList() }.add(spec)
        }
        return spec.table
    }

    /**
     * Says which select reads the table: the joins asked for it ([join]), before and after, go to that select's `FROM`,
     * joined to its last item. Returns the select.
     */
    fun <Q : SelectQuery<*>> attachJoins(query: Q, table: Table<*>): Q {
        val alias = table.name
        readers[alias] = query
        pending.remove(alias)?.forEach { query.addJoin(it.table, JoinType.LEFT_OUTER_JOIN, it.on) }
        return query
    }

    /**
     * Refuses a statement with a join asked for a table that no select of it reads: its columns would refer to an
     * alias the statement does not declare.
     *
     * @throws IllegalStateException naming the table and the join
     */
    fun checkJoins() {
        val (alias, specs) = pending.entries.firstOrNull() ?: return
        throw IllegalStateException(
            "joined ${specs.joinToString { it.table.name }} to $alias," +
                " which no select of the statement reads (attachJoins)",
        )
    }
}
