package br.com.wdc.framework.jooq

import br.com.wdc.framework.domain.exception.InvalidRequestException
import java.math.BigDecimal
import java.time.LocalDateTime
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.jooq.DSLContext
import org.jooq.ExecuteContext
import org.jooq.ExecuteListener
import org.jooq.Record
import org.jooq.SQLDialect
import org.jooq.impl.DSL
import org.jooq.impl.DefaultConfiguration

/**
 * An update's columns, each set only when its field changed, and the `UPDATE` they make, which goes out only when one
 * was set: the same on each database. Subclasses pick the database.
 */
abstract class ChangedColumnsTest(private val database: TestDatabase) {

    private lateinit var fixture: CatalogFixture
    private lateinit var dsl: DSLContext

    /** The `UPDATE` statements sent, as SQL. */
    private val updates = mutableListOf<String>()

    @BeforeTest
    fun setUp() {
        fixture = CatalogFixture(database)
        val counting = object : ExecuteListener {
            override fun executeStart(ctx: ExecuteContext) {
                val sql = ctx.sql() ?: return
                if (sql.trimStart().startsWith("update", ignoreCase = true)) updates += sql
            }
        }
        dsl = DSL.using(
            DefaultConfiguration()
                .set(TransactionAwareConnectionProvider(database.dataSource))
                .set(database.dialect)
                .set(database.settings)
                .set(DataGuard(), counting),
        )
    }

    /** Title 1 as stored: Dawn, a novel printed in São Paulo, $30.50, five copies. */
    private fun stored() = Title(
        id = 1, name = "Dawn", genre = "novel", city = "São Paulo", price = BigDecimal("30.50"), copies = 5,
        publisherId = 1,
    )

    /** A projection marking [fields] of a title. */
    private fun marking(vararg fields: (Title) -> Unit) = Title().apply { fields.forEach { it(this) } }

    private val all = marking(
        { it.name = "" }, { it.genre = "" }, { it.city = "" }, { it.price = BigDecimal.ZERO }, { it.copies = 0 },
    )

    private fun columns(newBean: Title, oldBean: Title?, projection: Title = all) =
        ChangedColumns(dsl, TITLE, newBean, oldBean, projection)

    private fun listed(columns: ChangedColumns<Title>): Boolean {
        columns.set(TITLE.NAME, Title::name)
        columns.set(TITLE.GENRE, Title::genre)
        columns.set(TITLE.CITY, Title::city)
        columns.set(TITLE.PRICE, Title::price)
        columns.set(TITLE.COPIES, Title::copies)
        return columns.execute(TITLE.ID.eq(1L))
    }

    private fun row(): Record = dsl.selectFrom(TITLE).where(TITLE.ID.eq(1L)).fetchOne()!!

    @Test
    fun onlyTheColumnsWhoseFieldsChanged_areSet() {
        val newBean = stored().apply { name = "Dusk"; copies = 9 }
        assertTrue(listed(columns(newBean, stored())))
        assertEquals(1, updates.size)
        val sql = updates.single().lowercase()
        assertTrue("name" in sql && "copies" in sql, sql)
        assertFalse("genre" in sql || "city" in sql || "price" in sql, sql)
        val row = row()
        assertEquals("Dusk", row[TITLE.NAME])
        assertEquals(9, row[TITLE.COPIES])
        assertEquals("novel", row[TITLE.GENRE])
    }

    @Test
    fun nothingChanged_sendsNoUpdate_andAnswersFalse() {
        val columns = columns(stored(), stored())
        assertFalse(listed(columns))
        assertTrue(columns.isEmpty)
        assertTrue(updates.isEmpty())
    }

    @Test
    fun aFieldTheProjectionLeavesOut_isNotSet() {
        val newBean = stored().apply { name = "Dusk"; city = "Santos" }
        assertTrue(listed(columns(newBean, stored(), marking({ it.name = "" }))))
        val row = row()
        assertEquals("Dusk", row[TITLE.NAME])
        assertEquals("São Paulo", row[TITLE.CITY])
    }

    @Test
    fun withNoOldBean_everyMarkedFieldIsSet_andANullClearsItsColumn() {
        val newBean = stored().apply { city = null }
        val columns = columns(newBean, null)
        assertTrue(listed(columns))
        assertNull(row()[TITLE.CITY])
        assertEquals("Dawn", row()[TITLE.NAME])
    }

    @Test
    fun againstTheEmptyEntity_onlyTheFieldsWithAValueAreSet() {
        // no projection nor old state: a null is absent, not a clear
        val newBean = Title(id = 1, name = "Dusk")
        assertTrue(listed(columns(newBean, Title())))
        val row = row()
        assertEquals("Dusk", row[TITLE.NAME])
        assertEquals("São Paulo", row[TITLE.CITY])
        assertEquals(5, row[TITLE.COPIES])
    }

    @Test
    fun eachSet_answersWhetherItSetItsColumn_andChangedAsksAFieldNoColumnHolds() {
        val newBean = stored().apply { genre = "essay"; publisherName = "Ana Press" }
        val projection = marking({ it.name = "" }, { it.genre = "" }, { it.publisherName = "" })
        val columns = columns(newBean, stored(), projection)
        assertFalse(columns.set(TITLE.NAME, Title::name))
        assertTrue(columns.set(TITLE.GENRE, Title::genre))
        assertTrue(columns.changed(Title::publisherName))
        assertFalse(columns.changed(Title::city)) // the projection leaves it out
    }

    @Test
    fun aDerivedValue_isComparedByContent_evenAsBytes() {
        val columns = columns(stored(), stored())
        // two arrays of the same bytes are the same value
        assertFalse(columns.changed { it.name?.toByteArray() })
        val renamed = columns(stored().apply { name = "Dusk" }, stored())
        assertTrue(renamed.changed { it.name?.toByteArray() })
    }

    @Test
    fun aConversion_runsOnlyForAColumnThatIsSet_andNeverOnANull() {
        val converted = mutableListOf<String>()
        val convert = { value: String -> converted += value; value.uppercase() }
        val unchanged = columns(stored(), stored())
        assertFalse(unchanged.set(TITLE.NAME, Title::name, convert))
        assertTrue(converted.isEmpty())

        val cleared = columns(stored().apply { name = null }, stored())
        assertTrue(cleared.set(TITLE.NAME, Title::name, convert))
        assertTrue(converted.isEmpty())

        val renamed = columns(stored().apply { name = "Dusk" }, stored())
        assertTrue(renamed.set(TITLE.NAME, Title::name, convert))
        assertTrue(renamed.execute(TITLE.ID.eq(1L)))
        assertEquals(listOf("Dusk"), converted)
        assertEquals("DUSK", row()[TITLE.NAME])
    }

    @Test
    fun aCheckInTheConversion_checksWhatIsWritten() {
        val columns = columns(stored().apply { copies = 0 }, stored())
        val failure = assertFailsWith<InvalidRequestException> {
            columns.set(TITLE.COPIES, Title::copies) { if (it < 1) throw InvalidRequestException("none") else it }
        }
        assertEquals("none", failure.message)
    }

    @Test
    fun setIfNotNull_leavesTheColumnAsItIs_forANull() {
        val columns = columns(stored().apply { name = null }, stored())
        assertFalse(columns.setIfNotNull(TITLE.NAME, Title::name))
        assertFalse(columns.execute(TITLE.ID.eq(1L)))
        assertTrue(updates.isEmpty())
        assertEquals("Dawn", row()[TITLE.NAME])

        val renamed = columns(stored().apply { name = "Dusk" }, stored())
        assertTrue(renamed.setIfNotNull(TITLE.NAME, Title::name) { it.uppercase() })
        assertTrue(renamed.execute(TITLE.ID.eq(1L)))
        assertEquals("DUSK", row()[TITLE.NAME])
    }

    @Test
    fun setAll_writesOneFieldInSeveralColumns() {
        val columns = columns(stored().apply { name = "Dusk" }, stored())
        assertTrue(columns.setAll(Title::name) { mapOf(TITLE.NAME to it, TITLE.NAME_PT to it?.let { n -> "$n (pt)" }) })
        assertTrue(columns.execute(TITLE.ID.eq(1L)))
        assertEquals("Dusk (pt)", row()[TITLE.NAME_PT])
    }

    @Test
    fun put_setsAColumnByARuleOfItsOwn_anExpressionToo() {
        val columns = columns(stored(), stored())
        columns.put(TITLE.COPIES, TITLE.COPIES.plus(10))
        columns.put(TITLE.GENRE, "saga")
        assertTrue(columns.execute(TITLE.ID.eq(1L)))
        assertEquals(15, row()[TITLE.COPIES])
        assertEquals("saga", row()[TITLE.GENRE])
    }

    @Test
    fun noRowPicked_answersFalse() {
        val columns = columns(stored().apply { name = "Dusk" }, stored())
        columns.set(TITLE.NAME, Title::name)
        assertFalse(columns.execute(TITLE.ID.eq(99L)))
        assertEquals(1, updates.size)
    }

    @Test
    fun whatIsWritten_goesThroughTheDataGuard() {
        val columns = columns(stored().apply { name = "half \uD800 pair" }, stored())
        columns.set(TITLE.NAME, Title::name)
        assertFailsWith<InvalidRequestException> { columns.execute(TITLE.ID.eq(1L)) }
        assertEquals("Dawn", row()[TITLE.NAME])
    }

    @Test
    fun aDateTime_isWrittenAsItsConversionCutsIt() {
        val newBean = stored().apply { catalogued = LocalDateTime.parse("2021-06-01T10:20:30.123456789") }
        val columns = columns(newBean, stored(), marking({ it.catalogued = LocalDateTime.MIN }))
        assertTrue(columns.set(TITLE.CATALOGUED, Title::catalogued, DataGuard::timestamp))
        assertTrue(columns.execute(TITLE.ID.eq(1L)))
        assertEquals(LocalDateTime.parse("2021-06-01T10:20:30.123456"), row()[TITLE.CATALOGUED])
    }
}

class H2ChangedColumnsTest : ChangedColumnsTest(TestDatabase.h2())

class PostgresChangedColumnsTest : ChangedColumnsTest(TestDatabase.postgres())

/** The rule that decides, field by field, what an update writes: no database is reached. */
class ChangedColumnsRuleTest {

    private val dsl = DSL.using(SQLDialect.H2)

    private class Picture(var bytes: ByteArray? = null)

    private val marked = Title(name = "~")

    private fun nameChanged(newBean: Title, oldBean: Title?, projection: Title = marked) =
        ChangedColumns(dsl, TITLE, newBean, oldBean, projection).changed(Title::name)

    private fun bytesChanged(newBean: Picture, oldBean: Picture?) =
        ChangedColumns(dsl, TITLE, newBean, oldBean, Picture(ByteArray(0))).changed(Picture::bytes)

    @Test
    fun bytes_areComparedByContent() {
        // two reads of the same image are two arrays: equal content is no change
        assertFalse(bytesChanged(Picture(byteArrayOf(1, 2, 3)), Picture(byteArrayOf(1, 2, 3))))
        assertTrue(bytesChanged(Picture(byteArrayOf(1, 2, 3)), Picture(byteArrayOf(1, 2, 4))))
        assertTrue(bytesChanged(Picture(byteArrayOf(1, 2, 3)), Picture(null)))
        assertTrue(bytesChanged(Picture(null), Picture(byteArrayOf(1, 2, 3))))
        assertFalse(bytesChanged(Picture(null), Picture(null)))
    }

    @Test
    fun withoutTheOldState_everyMarkedFieldIsWritten() {
        assertTrue(nameChanged(Title(1L, "a"), null))
        // including null, which clears the value
        assertTrue(nameChanged(Title(1L, null), null))
    }

    @Test
    fun withTheOldState_onlyWhatDiffersIsWritten() {
        assertTrue(nameChanged(Title(1L, "a"), Title(1L, "b")))
        assertTrue(nameChanged(Title(1L, null), Title(1L, "b")))
        assertFalse(nameChanged(Title(1L, "a"), Title(1L, "a")))
    }

    @Test
    fun aFieldTheProjectionDoesNotMark_isNeverWritten() {
        assertFalse(nameChanged(Title(1L, "a"), Title(1L, "b"), Title()))
        assertFalse(nameChanged(Title(1L, "a"), null, Title()))
    }
}
