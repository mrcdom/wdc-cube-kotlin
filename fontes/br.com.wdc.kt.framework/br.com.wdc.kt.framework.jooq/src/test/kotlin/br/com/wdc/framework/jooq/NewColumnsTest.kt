package br.com.wdc.framework.jooq

import br.com.wdc.framework.domain.exception.ConstraintViolationException
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.projection.PV
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.sql.Connection
import java.sql.PreparedStatement
import java.time.LocalDateTime
import javax.sql.DataSource
import kotlin.test.BeforeTest
import kotlin.test.assertContentEquals
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Instant
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Record
import org.jooq.impl.DSL
import org.jooq.impl.DataSourceConnectionProvider
import org.jooq.impl.DefaultConfiguration

/**
 * An insert writes the fields the projection marks and the bean gives a value, and leaves the others to their columns'
 * defaults: the same on each database. Subclasses pick the database.
 *
 * The coupons: an identity, a unique code, a status that defaults to `NEW`, a discount that defaults to 10, the author
 * it names (a foreign key), and when it was created.
 */
abstract class NewColumnsTest(private val database: TestDatabase) {

    /** Without the guard: to prepare and to look at what was stored. */
    private lateinit var plain: DSLContext
    private lateinit var dsl: DSLContext
    private lateinit var library: Library

    @BeforeTest
    fun setUp() {
        plain = DSL.using(TransactionAwareConnectionProvider(database.dataSource), database.dialect, database.settings)
        database.dataSource.connection.use { JsonDialect.of(database.dialect).initialize(it) }
        database.ddl.forEach { plain.execute(it) }
        plain.insertInto(AUTHOR).set(AUTHOR.ID, 1L).set(AUTHOR.NAME, "Machado").execute()
        plain.insertInto(AUTHOR).set(AUTHOR.ID, 2L).set(AUTHOR.NAME, "Clarice").execute()
        // as a repository writes: through the guard
        dsl = DSL.using(
            DefaultConfiguration()
                .set(TransactionAwareConnectionProvider(database.dataSource))
                .set(database.dialect)
                .set(database.settings)
                .set(DataGuard()),
        )
        library = Library { dsl }
    }

    private val created = Instant.parse("2026-12-30T10:00:00Z")

    private fun full() = Coupon(id = 7L, code = "C1", status = "USED", discount = 2.5, created = created, author = Author(id = 2L))

    /** A coupon's insert, as its repository would list it. */
    private fun columnsOf(coupon: Coupon, projection: Coupon?) = NewColumns(dsl, COUPON, coupon, projection)
        .put(COUPON.ID, coupon.id)
        .set(COUPON.CODE, Coupon::code)
        .set(COUPON.STATUS, Coupon::status) { it?.trim()?.takeIf(String::isNotEmpty) }
        .set(COUPON.DISCOUNT, Coupon::discount) { it?.let(DataGuard::decimal) }
        .set(COUPON.CREATED, Coupon::created) { it?.let(DataGuard::timestamp) }
        .set(COUPON.AUTHOR_ID, { it.author?.id })

    private fun row(id: Long = 7L): Record = plain.selectFrom(COUPON).where(COUPON.ID.eq(id)).fetchOne()!!

    @Test
    fun withoutAProjection_everyFieldWithAValueGoesIn() {
        assertEquals(1, columnsOf(full(), null).execute())

        val row = row()
        assertEquals("C1", row.get(COUPON.CODE))
        assertEquals("USED", row.get(COUPON.STATUS))
        assertEquals(BigDecimal("2.50"), row.get(COUPON.DISCOUNT))
        assertEquals(LocalDateTime.of(2026, 12, 30, 10, 0), row.get(COUPON.CREATED))
        assertEquals(2L, row.get(COUPON.AUTHOR_ID))
    }

    @Test
    fun aFieldWithoutAValue_leavesItsColumnToItsDefault() {
        columnsOf(Coupon(id = 7L, code = "C1"), null).execute()

        val row = row()
        assertEquals("NEW", row.get(COUPON.STATUS))
        assertEquals(BigDecimal("10.00"), row.get(COUPON.DISCOUNT))
        assertNull(row.get(COUPON.CREATED))
        assertNull(row.get(COUPON.AUTHOR_ID))
    }

    @Test
    fun aFieldTheProjectionDoesNotMark_staysOut_whateverValueTheBeanGives() {
        columnsOf(full(), Coupon(code = PV.str)).execute()

        val row = row()
        assertEquals("C1", row.get(COUPON.CODE))
        assertEquals("NEW", row.get(COUPON.STATUS))
        assertEquals(BigDecimal("10.00"), row.get(COUPON.DISCOUNT))
        assertNull(row.get(COUPON.AUTHOR_ID))
    }

    @Test
    fun aRelationsKey_goesInExactlyWhenTheProjectionMarksTheKey() {
        val authorId: (Coupon) -> Any? = { it.author?.id }
        val columns = { projection: Coupon? -> NewColumns(dsl, COUPON, full(), projection) }

        // a marker of the key: the projection a repository writes, and the one the mapping marks
        assertTrue(columns(Coupon(author = Author(id = PV.i64))).marks(authorId))
        val markedByTheMapping = Coupon().also { projection ->
            library.couponQuery.fields().single { it.name == "author.id" }.mark(projection)
        }
        assertTrue(columns(markedByTheMapping).marks(authorId))
        // the relation without its key, or no relation: the column is not picked
        assertFalse(columns(Coupon(author = Author(name = PV.str))).marks(authorId))
        assertFalse(columns(Coupon(code = PV.str)).marks(authorId))
        // with no projection, the bean decides
        assertTrue(columns(null).carries(authorId))
        assertFalse(NewColumns(dsl, COUPON, full().also { it.author = null }, null).carries(authorId))

        columnsOf(full(), Coupon(code = PV.str, author = Author(id = PV.i64))).execute()
        assertEquals(2L, row().get(COUPON.AUTHOR_ID))
    }

    @Test
    fun aConversion_getsTheNullToo_asInAnUpdate_andMayGiveTheColumnItsValueForNone() {
        NewColumns(dsl, COUPON, Coupon(code = "C1"), null)
            .put(COUPON.ID, 7L)
            .set(COUPON.CODE, Coupon::code)
            .set(COUPON.DISCOUNT, Coupon::discount) { it?.let(DataGuard::decimal) ?: BigDecimal.ZERO }
            .execute()

        assertEquals(BigDecimal("0.00"), row().get(COUPON.DISCOUNT))
    }

    @Test
    fun aNullTheConversionGives_leavesTheColumnOut() {
        columnsOf(full().also { it.status = "   " }, null).execute()

        assertEquals("NEW", row().get(COUPON.STATUS))
    }

    @Test
    fun aConversion_ofAFieldTheProjectionDoesNotMark_neverRuns() {
        NewColumns(dsl, COUPON, full(), Coupon(code = PV.str))
            .put(COUPON.ID, 7L)
            .set(COUPON.CODE, Coupon::code)
            .set(COUPON.DISCOUNT, Coupon::discount) { fail("not marked") }
            .execute()

        assertEquals(BigDecimal("10.00"), row().get(COUPON.DISCOUNT))
    }

    @Test
    fun putAndPutExpression_areTheRepositorysOwn_whateverTheProjectionSays() {
        NewColumns(dsl, COUPON, full(), Coupon())
            .put(COUPON.ID, 7L)
            .putExpression(COUPON.CODE, DSL.upper(DSL.inline("c1")))
            .put(COUPON.STATUS, null)
            .set(COUPON.STATUS, Coupon::status)
            .execute()

        assertEquals("C1", row().get(COUPON.CODE))
        assertEquals("NEW", row().get(COUPON.STATUS), "a null put leaves the column out")
    }

    @Test
    fun setNull_writesNullIntoAColumnThatHasADefault() {
        columnsOf(Coupon(id = 7L, code = "C1"), null).setNull(COUPON.DISCOUNT).execute()

        assertNull(row().get(COUPON.DISCOUNT))
    }

    private fun codeColumns(code: String?): Map<Field<*>, Any?> =
        mapOf(COUPON.CODE to code, COUPON.STATUS to code?.let { "FOR $it" })

    @Test
    fun setAll_writesTheColumnsAFieldMakes_whenItGoesIn() {
        NewColumns(dsl, COUPON, full(), null)
            .put(COUPON.ID, 7L)
            .setAll(Coupon::code, ::codeColumns)
            .execute()

        assertEquals("C1", row().get(COUPON.CODE))
        assertEquals("FOR C1", row().get(COUPON.STATUS))

        assertFalse(NewColumns(dsl, COUPON, full(), Coupon()).carries(Coupon::code))
        val withoutCode = Coupon(id = 8L)
        assertTrue(NewColumns(dsl, COUPON, withoutCode, null).marks(Coupon::code))
        assertFalse(NewColumns(dsl, COUPON, withoutCode, null).carries(Coupon::code))
    }

    @Test
    fun setAll_getsTheNullToo_andAColumnGivenNullIsLeftOut() {
        NewColumns(dsl, COUPON, Coupon(), null)
            .put(COUPON.ID, 7L)
            .setAll(Coupon::code) { mapOf(COUPON.CODE to (it ?: "NONE"), COUPON.STATUS to null) }
            .execute()

        assertEquals("NONE", row().get(COUPON.CODE))
        assertEquals("NEW", row().get(COUPON.STATUS))
    }

    @Test
    fun anExpressionGivenAsAValue_isRefused_namingTheColumn_andPutExpression() {
        val columns = NewColumns(dsl, COUPON, full(), null)
        val inSetAll = assertFailsWith<IllegalArgumentException> {
            columns.setAll(Coupon::code) { mapOf(COUPON.CODE to DSL.upper(COUPON.STATUS)) }
        }
        assertTrue("CODE" in inSetAll.message!! && "putExpression" in inSetAll.message!!, inSetAll.message)
        // a subquery, and even a bind value made with DSL.val: parts of a query, never a column's value
        assertFailsWith<IllegalArgumentException> {
            columns.setAll(Coupon::code) { mapOf(COUPON.CODE to DSL.select(COUPON.STATUS).from(COUPON)) }
        }
        @Suppress("UNCHECKED_CAST")
        val untyped = COUPON.CODE as Field<Any?>
        assertFailsWith<IllegalArgumentException> { columns.put(untyped, DSL.upper(COUPON.STATUS)) }
        assertFailsWith<IllegalArgumentException> { columns.put(untyped, DSL.`val`("C2")) }
    }

    @Test
    fun aValue_isWrittenAsItsColumnKeepsIt_andReturningGivesItBack() {
        // the column keeps two decimal places and microseconds: what comes back is what a read of the row says
        val coupon = Coupon(code = "N1", discount = 2.676, created = Instant.parse("2025-03-04T05:06:07.123456789Z"))
        val inserted = columnsOf(coupon, null).insert().returning(COUPON.ID, COUPON.DISCOUNT).fetchOne()!!

        val id = assertNotNull(inserted.get(COUPON.ID), "the identity, when no key is put")
        assertEquals(BigDecimal("2.68"), inserted.get(COUPON.DISCOUNT))
        assertEquals(LocalDateTime.of(2025, 3, 4, 5, 6, 7, 123_456_000), row(id).get(COUPON.CREATED))
    }

    @Test
    fun theInsert_takesWhatFollowsIt_aConflictDoneNothing() {
        assertEquals(1, columnsOf(full(), null).execute())

        // on H2 jOOQ runs the clause as a MERGE by the key named
        val again = columnsOf(full().also { it.code = "C2" }, null).insert().onConflict(COUPON.ID).doNothing().execute()
        assertEquals(0, again)
        assertEquals("C1", row().get(COUPON.CODE))
    }

    @Test
    fun bytes_ofAGeneratedColumn_areBoundAsTheyAre_byAnyWrite_neverAsABlobMadeOnTheConnection() {
        // jOOQ's own binds a byte[] on H2 as a Blob of the connection's, which H2 keeps in the session for minutes;
        // the generated column binds through Binary.BytesBinding
        val noBlobs = DSL.using(
            DefaultConfiguration()
                .set(DataSourceConnectionProvider(WithoutBlobs(database.dataSource)))
                .set(database.dialect)
                .set(database.settings)
                .set(DataGuard()),
        )
        val cover = ByteArray(50_000) { (it % 251).toByte() }
        val book = Book(id = 40L, title = "Covered", cover = cover)

        assertEquals(1, NewColumns(noBlobs, BOOK, book, null).put(BOOK.ID, book.id).set(BOOK.COVER, Book::cover).execute())
        val again = Book(id = 40L, cover = cover.reversedArray())
        val changed = ChangedColumns(noBlobs, BOOK, again, book, Book(cover = ByteArray(0)))
        assertTrue(changed.set(BOOK.COVER, Book::cover))
        assertTrue(changed.execute(BOOK.ID.eq(40L)), "an update binds them so too")
        assertContentEquals(cover.reversedArray(), plain.select(BOOK.COVER).from(BOOK).where(BOOK.ID.eq(40L)).fetchOne()!!.value1())

        // and a write by hand, through the column alone
        assertEquals(1, noBlobs.insertInto(BOOK).set(BOOK.ID, 41L).set(BOOK.TITLE, "By hand").set(BOOK.COVER, cover).execute())
        assertEquals(1, noBlobs.update(BOOK).set(BOOK.COVER, cover.copyOf(10)).where(BOOK.ID.eq(41L)).execute())
        assertContentEquals(cover.copyOf(10), noBlobs.select(BOOK.COVER).from(BOOK).where(BOOK.COVER.eq(cover.copyOf(10))).fetchOne()!!.value1())
    }

    /** A data source whose connections refuse to make a `Blob`, as do the statements they prepare. */
    private class WithoutBlobs(private val delegate: DataSource) : DataSource by delegate {
        override fun getConnection(): Connection = refusingBlobs(delegate.connection)

        override fun getConnection(username: String?, password: String?): Connection =
            refusingBlobs(delegate.getConnection(username, password))

        private fun refusingBlobs(connection: Connection): Connection {
            lateinit var outer: Connection
            outer = proxy(Connection::class.java) { method, args ->
                if (method.name == "createBlob") throw AssertionError("a Blob made on the connection")
                val result = call(connection, method, args)
                // what jOOQ makes a Blob on: the statement's connection
                if (result is PreparedStatement) {
                    proxy(PreparedStatement::class.java) { m, a -> if (m.name == "getConnection") outer else call(result, m, a) }
                } else {
                    result
                }
            }
            return outer
        }

        private fun <T> proxy(type: Class<T>, handler: (Method, Array<Any?>?) -> Any?): T =
            type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args -> handler(method, args) })

        private fun call(target: Any, method: Method, args: Array<Any?>?): Any? = try {
            method.invoke(target, *(args ?: emptyArray()))
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }
    }

    @Test
    fun whatTheDataRefuses_isNamed_andAValueNoColumnHolds_isRefusedBeforeItRuns() {
        assertEquals(1, columnsOf(Coupon(code = "D1"), null).execute())

        // the code is unique
        assertFailsWith<ConstraintViolationException> { columnsOf(Coupon(code = "D1"), null).execute() }
        // an author that does not exist
        assertFailsWith<ConstraintViolationException> {
            columnsOf(Coupon(code = "D2", author = Author(id = 999L)), null).execute()
        }
        // a code longer than the column
        val tooLong = assertFailsWith<InvalidRequestException> { columnsOf(Coupon(code = "x".repeat(21)), null).execute() }
        assertFalse(tooLong is ConstraintViolationException, "$tooLong")
        // half of a pair
        assertFailsWith<InvalidRequestException> { columnsOf(Coupon(code = "half \uD83D"), null).execute() }

        assertEquals(1, plain.fetchCount(COUPON), "only the first went in")
    }
}

class H2NewColumnsTest : NewColumnsTest(TestDatabase.h2())

class PostgresNewColumnsTest : NewColumnsTest(TestDatabase.postgres())
