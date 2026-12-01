package br.com.wdc.framework.jooq

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.jooq.DSLContext
import org.jooq.Name
import org.jooq.Record
import org.jooq.Table
import org.jooq.TableField
import org.jooq.UniqueKey
import org.jooq.exception.DataAccessException
import org.jooq.impl.DSL
import org.jooq.impl.Internal
import org.jooq.impl.SQLDataType
import org.jooq.impl.TableImpl

/**
 * AUTHOR as a mapping that names a column the table does not have: the `INSERT`, which leaves a null out, goes
 * through; the read of the inserted row fails.
 */
private class TStrayAuthor(alias: Name = DSL.name("AUTHOR"), aliased: Table<Record>? = null) : TableImpl<Record>(alias, null, aliased) {
    val ID: TableField<Record, Long?> = createField(DSL.name("ID"), SQLDataType.BIGINT.nullable(false), this)
    val NAME: TableField<Record, String?> = createField(DSL.name("NAME"), SQLDataType.VARCHAR(100), this)
    val GHOST: TableField<Record, String?> = createField(DSL.name("GHOST"), SQLDataType.VARCHAR(10), this)

    override fun getPrimaryKey(): UniqueKey<Record> =
        Internal.createUniqueKey(this, DSL.name("PK_AUTHOR"), arrayOf<TableField<Record, *>>(ID), true)

    override fun `as`(alias: String): TStrayAuthor = TStrayAuthor(DSL.name(alias), this)
}

private class Stray(var id: Long? = null, var name: String? = null, var ghost: String? = null)

/**
 * On H2 the insert by projection is two round trips — the `INSERT`, then the `SELECT` of the row. Outside a
 * transaction they are one unit: an insert that is told to have failed leaves nothing written.
 */
class H2InsertReadBackTest {

    private val database = TestDatabase.h2()
    private lateinit var dsl: DSLContext

    @BeforeTest
    fun setUp() {
        dsl = DSL.using(TransactionAwareConnectionProvider(database.dataSource), database.dialect, database.settings)
        database.dataSource.connection.use { JsonDialect.of(database.dialect).initialize(it) }
        database.ddl.forEach { dsl.execute(it) }
    }

    @Test
    fun anInsertWhoseReadBackFails_leavesNoRow() {
        val strayAuthor = TStrayAuthor()
        val query = JsonQueryBuilder<Stray, TStrayAuthor>()
            .setAlias("s").setBeanFactory(::Stray).setTableFactory(strayAuthor::`as`).setDSLContextSupplier { dsl }
            .addI64("id", { it.id }, { b, v -> b.id = v }, { it.ID })
            .addStr("name", { it.name }, { b, v -> b.name = v }, { it.NAME })
            .addStr("ghost", { it.ghost }, { b, v -> b.ghost = v }, { it.GHOST })
            .build()

        val bean = Stray(
            id = 50L,
            name = "Half done",
        )
        assertFailsWith<DataAccessException> { query.insert(bean) }
        assertEquals(0, dsl.fetchCount(AUTHOR, AUTHOR.ID.eq(50L)), "the INSERT that went through was undone")

        // the contrast: the same row, through a mapping the table answers, stays
        val whole = Author(
            id = 50L,
            name = "Whole",
        )
        Library { dsl }.authorQuery.insert(whole)
        assertEquals(1, dsl.fetchCount(AUTHOR, AUTHOR.ID.eq(50L)))
    }
}
