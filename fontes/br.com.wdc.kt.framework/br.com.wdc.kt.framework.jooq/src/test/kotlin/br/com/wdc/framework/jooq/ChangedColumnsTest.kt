package br.com.wdc.framework.jooq

import br.com.wdc.framework.domain.exception.InvalidRequestException
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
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

    private class Shelf(val id: Long, val books: Int = 0)

    private class Library(val shelves: List<Shelf>? = null)

    @Test
    fun aRelation_isComparedByWhatTheUpdateWrites_itsIdsOrItsValues() {
        fun columns(vararg now: Shelf) = ChangedColumns(
            dsl, TITLE, Library(now.toList()), Library(listOf(Shelf(1), Shelf(2))), Library(emptyList()),
        )
        assertTrue(columns(Shelf(1), Shelf(2)).changed(Library::shelves), "as it is, it changed whenever it is read")
        assertFalse(columns(Shelf(1), Shelf(2)).changed { it.shelves?.map(Shelf::id) })
        assertTrue(columns(Shelf(2), Shelf(1)).changed { it.shelves?.map(Shelf::id) })
        assertTrue(columns(Shelf(1, books = 9), Shelf(2)).changed { it.shelves?.map { s -> s.id to s.books } })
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
    fun aConversion_runsOnlyForAColumnThatIsSet() {
        val converted = mutableListOf<String?>()
        val convert = { value: String? -> converted += value; value?.uppercase() }
        val unchanged = columns(stored(), stored())
        assertFalse(unchanged.set(TITLE.NAME, Title::name, convert))
        assertTrue(converted.isEmpty())

        val renamed = columns(stored().apply { name = "Dusk" }, stored())
        assertTrue(renamed.set(TITLE.NAME, Title::name, convert))
        assertTrue(renamed.execute(TITLE.ID.eq(1L)))
        assertEquals(listOf<String?>("Dusk"), converted)
        assertEquals("DUSK", row()[TITLE.NAME])
    }

    @Test
    fun aConversion_receivesANullToo_andMayGiveTheColumnsDefault() {
        val cleared = columns(stored().apply { city = null; genre = null }, stored())
        assertTrue(cleared.set(TITLE.CITY, Title::city) { it ?: "nowhere" })
        // a conversion that keeps the null clears the column
        assertTrue(cleared.set(TITLE.GENRE, Title::genre) { it?.uppercase() })
        assertTrue(cleared.execute(TITLE.ID.eq(1L)))
        assertEquals("nowhere", row()[TITLE.CITY])
        assertNull(row()[TITLE.GENRE])
    }

    @Test
    fun aCheckInTheConversion_checksWhatIsWritten() {
        val columns = columns(stored().apply { copies = 0 }, stored())
        val failure = assertFailsWith<InvalidRequestException> {
            columns.set(TITLE.COPIES, Title::copies) { if (it == null || it < 1) throw InvalidRequestException("none") else it }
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
    fun setIf_leavesTheColumnAsItIs_forAValueItsPredicateRefuses() {
        val blank = columns(stored().apply { name = " " }, stored())
        assertFalse(blank.setIf(TITLE.NAME, Title::name) { !it.isNullOrBlank() })
        assertFalse(blank.execute(TITLE.ID.eq(1L)))
        assertTrue(updates.isEmpty())
        assertEquals("Dawn", row()[TITLE.NAME])

        // the conversion runs only for a value the predicate takes
        val converted = mutableListOf<String?>()
        val renamed = columns(stored().apply { name = "Dusk" }, stored())
        val set = renamed.setIf(TITLE.NAME, Title::name, { !it.isNullOrBlank() }) { name ->
            converted += name
            name?.uppercase()
        }
        assertTrue(set)
        assertTrue(renamed.execute(TITLE.ID.eq(1L)))
        assertEquals(listOf<String?>("Dusk"), converted)
        assertEquals("DUSK", row()[TITLE.NAME])

        // a field that did not change is not even shown to the predicate
        val unchanged = columns(stored(), stored())
        assertFalse(unchanged.setIf(TITLE.NAME, Title::name) { error("not asked: the field did not change") })
    }

    @Test
    fun setAll_writesOneFieldInSeveralColumns() {
        val columns = columns(stored().apply { name = "Dusk" }, stored())
        assertTrue(columns.setAll(Title::name) { mapOf(TITLE.NAME to it, TITLE.NAME_PT to it?.let { n -> "$n (pt)" }) })
        assertTrue(columns.execute(TITLE.ID.eq(1L)))
        assertEquals("Dusk (pt)", row()[TITLE.NAME_PT])
    }

    @Test
    fun anExpressionGivenAsAValue_isRefused_namingTheColumn_andPutExpression() {
        val columns = columns(stored().apply { name = "Dusk" }, stored())
        val refused = assertFailsWith<IllegalArgumentException> {
            columns.setAll(Title::name) { mapOf(TITLE.NAME to DSL.upper(TITLE.GENRE)) }
        }
        assertTrue("NAME" in refused.message!! && "putExpression" in refused.message!!, refused.message)
    }

    @Test
    fun put_setsAColumnByARuleOfItsOwn_andPutExpressionAnExpression() {
        val columns = columns(stored(), stored())
        columns.putExpression(TITLE.COPIES, TITLE.COPIES.plus(10))
        columns.put(TITLE.GENRE, "saga")
        columns.put(TITLE.CITY, null)
        assertTrue(columns.execute(TITLE.ID.eq(1L)))
        assertEquals(15, row()[TITLE.COPIES])
        assertEquals("saga", row()[TITLE.GENRE])
        assertNull(row()[TITLE.CITY])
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
        assertTrue(columns.set(TITLE.CATALOGUED, Title::catalogued) { it?.let(DataGuard::timestamp) })
        assertTrue(columns.execute(TITLE.ID.eq(1L)))
        assertEquals(LocalDateTime.parse("2021-06-01T10:20:30.123456"), row()[TITLE.CATALOGUED])
    }

    // :: Dates, with no conversion

    private val dates = marking({ it.released = LocalDate.MIN }, { it.catalogued = LocalDateTime.MIN })

    @Test
    fun theGuard_cutsAMomentAtTheMicrosecond_andRefusesTheYear10000() {
        val last = LocalDateTime.of(9999, 12, 31, 23, 59, 59, 999_999_999)
        val columns = columns(stored().apply { catalogued = last }, stored(), dates)
        assertTrue(columns.set(TITLE.CATALOGUED, Title::catalogued))
        // rounded, it would be the year 10000, which no reader of the row parses back
        assertTrue(columns.execute(TITLE.ID.eq(1L)))
        assertEquals(LocalDateTime.of(9999, 12, 31, 23, 59, 59, 999_999_000), row()[TITLE.CATALOGUED])

        for (outside in listOf(LocalDateTime.of(10_000, 1, 1, 0, 0), LocalDateTime.of(0, 12, 31, 0, 0))) {
            val refused = columns(stored().apply { catalogued = outside }, stored(), dates)
            refused.set(TITLE.CATALOGUED, Title::catalogued)
            assertFailsWith<InvalidRequestException>("$outside") { refused.execute(TITLE.ID.eq(1L)) }
        }
        val day = columns(stored().apply { released = LocalDate.of(10_000, 1, 1) }, stored(), dates)
        day.set(TITLE.RELEASED, Title::released)
        assertFailsWith<InvalidRequestException> { day.execute(TITLE.ID.eq(1L)) }
        assertEquals(LocalDateTime.of(9999, 12, 31, 23, 59, 59, 999_999_000), row()[TITLE.CATALOGUED])
    }

    @Test
    fun theFirstDay_andAWallClockTimeInADaylightSavingGap_areWrittenAsTheyAre() = inBerlin {
        val first = LocalDate.of(1, 1, 1)
        val newBean = stored().apply { released = first; catalogued = BERLIN_GAP }
        val columns = columns(newBean, stored(), dates)
        assertTrue(columns.set(TITLE.RELEASED, Title::released))
        assertTrue(columns.set(TITLE.CATALOGUED, Title::catalogued))
        assertTrue(columns.execute(TITLE.ID.eq(1L)))
        assertEquals(first, row()[TITLE.RELEASED])
        assertEquals(BERLIN_GAP, row()[TITLE.CATALOGUED])
        // a condition written by hand over a generated column binds as the column does
        assertEquals(1, dsl.fetchCount(TITLE, TITLE.CATALOGUED.eq(BERLIN_GAP).and(TITLE.RELEASED.eq(first))))

        // a table declared by hand: its columns bound through Zoneless.of
        val later = LocalDate.of(1, 1, 2)
        val moved = stored().apply { released = later; catalogued = BERLIN_GAP.plusMinutes(1) }
        val byHand = ChangedColumns(dsl, TITLE_BY_HAND, moved, newBean, dates)
        assertTrue(byHand.set(TITLE_BY_HAND.RELEASED, Title::released))
        assertTrue(byHand.set(TITLE_BY_HAND.CATALOGUED, Title::catalogued))
        assertTrue(byHand.execute(TITLE_BY_HAND.ID.eq(1L)))
        assertEquals(later, row()[TITLE.RELEASED])
        assertEquals(BERLIN_GAP.plusMinutes(1), row()[TITLE.CATALOGUED])
    }

    @Test
    fun aMomentAndATime_areCutAtTheirColumnsDigits_neverRoundedIntoTheNextDay() {
        dsl.insertInto(VISIT).set(VISIT.ID, 1L).execute()
        val lastSecond = LocalDateTime.of(2026, 12, 30, 23, 59, 59, 700_000_000)
        val newBean = Visit(id = 1, arrived = lastSecond, closes = LocalTime.MAX)
        val columns = ChangedColumns(dsl, VISIT, newBean, null, Visit(arrived = LocalDateTime.MIN, closes = LocalTime.MIN))
        assertTrue(columns.set(VISIT.ARRIVED, Visit::arrived))
        assertTrue(columns.set(VISIT.CLOSES, Visit::closes))
        assertTrue(columns.execute(VISIT.ID.eq(1L)))

        val row = dsl.select(VISIT.ARRIVED, VISIT.CLOSES).from(VISIT).where(VISIT.ID.eq(1L)).fetchOne()!!
        assertEquals(LocalDateTime.of(2026, 12, 30, 23, 59, 59), row.value1(), "the same day, at its last second")
        assertEquals(LocalTime.of(23, 59, 59, 999_000_000), row.value2())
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

    /** A field of any array type: codes, flags, a nested table. */
    private class AnyArray(var value: Any? = null)

    private fun arrayChanged(newValue: Any?, oldValue: Any?) =
        ChangedColumns(dsl, TITLE, AnyArray(newValue), AnyArray(oldValue), AnyArray(arrayOf<Any>())).changed(AnyArray::value)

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
    fun anArrayOfAnyType_isComparedByContent_nestedOnesToo() {
        assertFalse(arrayChanged(intArrayOf(1, 2), intArrayOf(1, 2)))
        assertTrue(arrayChanged(intArrayOf(1, 2), intArrayOf(2, 1)))
        assertFalse(arrayChanged(longArrayOf(7), longArrayOf(7)))
        assertFalse(arrayChanged(booleanArrayOf(true, false), booleanArrayOf(true, false)))
        assertFalse(arrayChanged(charArrayOf('a'), charArrayOf('a')))
        assertFalse(arrayChanged(doubleArrayOf(0.5), doubleArrayOf(0.5)))
        assertFalse(arrayChanged(arrayOf("a", "b"), arrayOf("a", "b")))
        assertTrue(arrayChanged(arrayOf("a", "b"), arrayOf("a", "c")))
        assertFalse(arrayChanged(arrayOf<Any>(intArrayOf(1), arrayOf("x")), arrayOf<Any>(intArrayOf(1), arrayOf("x"))))
        assertTrue(arrayChanged(arrayOf(intArrayOf(1)), arrayOf(intArrayOf(2))))
        // the same content in arrays of different types is a change
        assertTrue(arrayChanged(intArrayOf(1), longArrayOf(1)))
        assertTrue(arrayChanged(intArrayOf(1), null))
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
