package br.com.wdc.framework.jooq

import br.com.wdc.framework.domain.exception.ConstraintViolationException
import br.com.wdc.framework.domain.exception.InvalidRequestException
import java.math.BigDecimal
import java.sql.SQLException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.OffsetTime
import java.time.ZoneOffset
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import org.jooq.DSLContext
import org.jooq.SQLDialect
import org.jooq.exception.DataAccessException
import org.jooq.impl.DSL
import org.jooq.impl.DefaultConfiguration
import org.jooq.impl.SQLDataType

/**
 * What [DataGuard] refuses and how it names it — by itself, on a statement that goes through jOOQ, and on the insert
 * by projection of H2, which runs straight on JDBC and applies the guard by hand.
 */
class DataGuardTest {

    private val database = TestDatabase.h2()

    /** Without the guard: to prepare, to look at what was stored, and as the contrast. */
    private lateinit var plain: DSLContext
    private lateinit var guarded: DSLContext
    private lateinit var library: Library

    @BeforeTest
    fun setUp() {
        plain = DSL.using(TransactionAwareConnectionProvider(database.dataSource), database.dialect, database.settings)
        database.dataSource.connection.use { JsonDialect.of(database.dialect).initialize(it) }
        database.ddl.forEach { plain.execute(it) }
        guarded = DSL.using(
            DefaultConfiguration()
                .set(TransactionAwareConnectionProvider(database.dataSource))
                .set(database.dialect)
                .set(database.settings)
                .set(DataGuard()),
        )
        library = Library { guarded }
    }

    // :: Values

    @Test
    fun decimal_convertsAFiniteNumber_andRefusesNaNAndTheInfinities() {
        assertEquals(BigDecimal("12.34"), DataGuard.decimal(12.34))
        assertEquals(BigDecimal("-0.5"), DataGuard.decimal(-0.5))
        for (notANumber in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            assertFailsWith<InvalidRequestException>("$notANumber") { DataGuard.decimal(notANumber) }
        }
    }

    @Test
    fun timestamp_isCutAtTheMicrosecond_neverRoundedUp() {
        assertEquals(
            LocalDateTime.of(2024, 1, 15, 10, 30, 0, 123_456_000),
            DataGuard.timestamp(Instant.parse("2024-01-15T10:30:00.123456789Z")),
        )
        // rounded, the last instant of year 9999 would land in year 10000, which no reader of the row parses back
        assertEquals(
            LocalDateTime.of(9999, 12, 31, 23, 59, 59, 999_999_000),
            DataGuard.timestamp(Instant.parse("9999-12-31T23:59:59.999999999Z")),
        )
    }

    @Test
    fun timestamp_acceptsYears1To9999_andRefusesTheInstantsOutside() {
        fun instantAt(dateTime: LocalDateTime) = Instant.fromEpochSeconds(dateTime.toEpochSecond(ZoneOffset.UTC))

        val firstOfYear1 = LocalDateTime.of(1, 1, 1, 0, 0, 0)
        assertEquals(firstOfYear1, DataGuard.timestamp(instantAt(firstOfYear1)))
        val lastOfYear9999 = LocalDateTime.of(9999, 12, 31, 23, 59, 59)
        assertEquals(lastOfYear9999, DataGuard.timestamp(instantAt(lastOfYear9999)))

        val outside = listOf(
            instantAt(LocalDateTime.of(0, 12, 31, 23, 59, 59)),
            instantAt(LocalDateTime.of(10000, 1, 1, 0, 0, 0)),
            Instant.DISTANT_PAST,
            Instant.DISTANT_FUTURE,
            Instant.fromEpochSeconds(Long.MAX_VALUE),
            Instant.fromEpochSeconds(Long.MIN_VALUE),
        )
        for (instant in outside) {
            assertFailsWith<InvalidRequestException>("$instant") { DataGuard.timestamp(instant) }
        }
    }

    @Test
    fun wellFormed_tellsAPairFromHalfOfOne() {
        assertTrue(DataGuard.wellFormed(""))
        assertTrue(DataGuard.wellFormed("plain text"))
        assertTrue(DataGuard.wellFormed("😀"))
        assertTrue(DataGuard.wellFormed("before 😀 after 😀"))

        val halves = listOf(
            "\uD83D", // a high half, alone
            "text \uD83D", // a high half at the end
            "\uDE00", // a low half, alone
            "\uD83D then text", // a high half followed by something else
            "\uD83D😀", // a high half before a whole pair
            "😀\uDE00", // a low half after a whole pair
            "\uDE00\uD83D", // the two halves, in the wrong order
        )
        halves.forEachIndexed { i, text -> assertFalse(DataGuard.wellFormed(text), "case $i") }
    }

    // :: What a failure says of the request

    @Test
    fun violationOf_tellsAChangeTheDataRefuses_fromAValueNoColumnHolds_fromWhatIsNotTheRequestsFault() {
        fun of(state: String?) = DataGuard.violationOf(SQLException("refused (test)", state))

        for (state in listOf("23502", "23503", "23505", "23506", "23514", "23000")) {
            assertTrue(of(state) is ConstraintViolationException, "$state: ${of(state)}")
        }
        for (state in listOf("22001", "22003", "22021", "22025")) {
            val violation = of(state)
            assertTrue(violation != null && violation !is ConstraintViolationException, "$state: $violation")
        }
        // a syntax error, a lost connection, a date the server built wrong, a serialization failure: not the request's
        for (state in listOf(null, "42000", "08006", "22007", "40001", "")) {
            assertNull(of(state), "$state")
        }
    }

    // :: A statement's bind values

    @Test
    fun check_refusesABindValueNoColumnHolds_andLetsTheRestThrough() {
        val dsl = DSL.using(SQLDialect.H2)
        DataGuard.check(null)
        DataGuard.check(dsl.insertInto(AUTHOR).set(AUTHOR.ID, 1L).set(AUTHOR.NAME, "whole 😀"))
        DataGuard.check(dsl.select(DSL.`val`(1.5, SQLDataType.DOUBLE)))

        assertFailsWith<InvalidRequestException> {
            DataGuard.check(dsl.insertInto(AUTHOR).set(AUTHOR.ID, 1L).set(AUTHOR.NAME, "half \uD83D"))
        }
        assertFailsWith<InvalidRequestException> { DataGuard.check(dsl.select(DSL.`val`(Double.NaN, SQLDataType.DOUBLE))) }
        assertFailsWith<InvalidRequestException> {
            DataGuard.check(dsl.select(DSL.`val`(Double.NEGATIVE_INFINITY, SQLDataType.DOUBLE)))
        }
        assertFailsWith<InvalidRequestException> {
            DataGuard.check(dsl.select(DSL.`val`(Float.POSITIVE_INFINITY, SQLDataType.REAL)))
        }

        // a day or a moment of the years 1 to 9999, and no other
        DataGuard.check(dsl.select(Zoneless.value(LocalDate.of(1, 1, 1)), Zoneless.value(LocalDate.of(9999, 12, 31))))
        val outside = listOf<Any>(
            LocalDate.of(0, 12, 31), LocalDate.of(10_000, 1, 1), LocalDateTime.of(10_000, 1, 1, 0, 0),
            OffsetDateTime.of(0, 12, 31, 23, 0, 0, 0, ZoneOffset.UTC), java.time.Instant.parse("+10000-01-01T00:00:00Z"),
            java.time.Instant.parse("0000-12-31T23:59:59Z"),
        )
        for (value in outside) {
            assertFailsWith<InvalidRequestException>("$value") { DataGuard.check(dsl.select(DSL.`val`(value))) }
        }
    }

    @Test
    fun cut_bindsEachMomentAndTimeOfDayCutAtTheMicrosecond_andLeavesTheRest() {
        val nanos = 999_999_999
        val query = DSL.using(SQLDialect.H2).select(
            DSL.`val`(LocalDateTime.of(9999, 12, 31, 23, 59, 59, nanos)),
            DSL.`val`(LocalTime.MAX),
            DSL.`val`(OffsetDateTime.of(2026, 1, 15, 10, 0, 0, nanos, ZoneOffset.UTC)),
            DSL.`val`(OffsetTime.of(10, 0, 0, nanos, ZoneOffset.UTC)),
            DSL.`val`(java.time.Instant.parse("2026-01-15T10:00:00.999999999Z")),
            DSL.`val`(LocalDate.of(2026, 1, 15)),
            DSL.`val`("text"),
        )
        DataGuard.cut(query)
        assertEquals(
            listOf<Any>(
                LocalDateTime.of(9999, 12, 31, 23, 59, 59, 999_999_000),
                LocalTime.of(23, 59, 59, 999_999_000),
                OffsetDateTime.of(2026, 1, 15, 10, 0, 0, 999_999_000, ZoneOffset.UTC),
                OffsetTime.of(10, 0, 0, 999_999_000, ZoneOffset.UTC),
                java.time.Instant.parse("2026-01-15T10:00:00.999999Z"),
                LocalDate.of(2026, 1, 15),
                "text",
            ),
            query.bindValues,
        )
    }

    @Test
    fun aMoment_isCutAtTheDigitsItsTypeDeclares_orTheMicrosecond() {
        val moment = LocalDateTime.of(2026, 12, 30, 23, 59, 59, 987_654_321)
        val second = DataGuard.digitsOf(SQLDataType.LOCALDATETIME(0))
        assertEquals(LocalDateTime.of(2026, 12, 30, 23, 59, 59), DataGuard.cut(moment, second))
        val millisecond = DataGuard.digitsOf(SQLDataType.LOCALTIME(3))
        assertEquals(LocalTime.of(8, 0, 0, 987_000_000), DataGuard.cut(LocalTime.of(8, 0, 0, 987_654_321), millisecond))
        assertEquals(6, DataGuard.digitsOf(SQLDataType.LOCALDATETIME), "none declared: the microsecond")
        assertEquals(6, DataGuard.digitsOf(SQLDataType.LOCALDATETIME(9)), "the guard cuts at the microsecond at most")
        assertEquals(LocalDateTime.of(2026, 12, 30, 23, 59, 59, 987_654_000), DataGuard.cut(moment))
        // the helper for a write by hand: at the digits of the column, any other value as it is
        val atTheSecond = DSL.field(DSL.unquotedName("at"), SQLDataType.LOCALDATETIME(0))
        assertEquals(LocalDateTime.of(2026, 12, 30, 23, 59, 59), DataGuard.cut(moment, atTheSecond))
        assertEquals(LocalDateTime.of(2026, 12, 30, 23, 59, 59), DataGuard.cut(moment, VISIT.ARRIVED), "a generated column")
        assertEquals(LocalTime.of(8, 0, 0, 987_000_000), DataGuard.cut(LocalTime.of(8, 0, 0, 987_654_321), VISIT.CLOSES))
        val untyped = DSL.field(DSL.unquotedName("at"), SQLDataType.LOCALDATETIME)
        assertEquals(LocalDateTime.of(2026, 12, 30, 23, 59, 59, 987_654_000), DataGuard.cut(moment, untyped))
        assertEquals("text", DataGuard.cut("text", atTheSecond))
        assertNull(DataGuard.cut(null, atTheSecond))
        // a column declared with jOOQ's own type keeps its digits when it is bound with no zone
        val byHand = DSL.field(DSL.unquotedName("at"), SQLDataType.LOCALDATETIME(0))
        assertEquals(0, DataGuard.digitsOf(Zoneless.of(byHand).dataType))
    }

    // :: Through jOOQ

    @Test
    fun aStatementOfAGuardedContext_isRefusedBeforeItRuns_orHasItsFailureNamed() {
        guarded.insertInto(AUTHOR).set(AUTHOR.ID, 1L).set(AUTHOR.NAME, "First").execute()

        // the same key again: the data refuses it
        assertFailsWith<ConstraintViolationException> {
            guarded.insertInto(AUTHOR).set(AUTHOR.ID, 1L).set(AUTHOR.NAME, "Again").execute()
        }
        // a name longer than the column: the value is wrong, no constraint is involved
        val tooLong = assertFailsWith<InvalidRequestException> {
            guarded.insertInto(AUTHOR).set(AUTHOR.ID, 2L).set(AUTHOR.NAME, "x".repeat(101)).execute()
        }
        assertFalse(tooLong is ConstraintViolationException, "$tooLong")
        // half of a pair: H2 would store it, and then fail every listing of the table
        assertFailsWith<InvalidRequestException> {
            guarded.insertInto(AUTHOR).set(AUTHOR.ID, 3L).set(AUTHOR.NAME, "half \uD83D").execute()
        }
        assertEquals(1, plain.fetchCount(AUTHOR))

        // without the guard the refusal is the database's own, which a caller cannot tell from a server failure
        assertFailsWith<DataAccessException> {
            plain.insertInto(AUTHOR).set(AUTHOR.ID, 1L).set(AUTHOR.NAME, "Again").execute()
        }
    }

    @Test
    fun aSecondConditionOnOneField_isCheckedAsTheFirst() {
        val criteria = BookCriteria()
            .withTitle { it.startingWith("whole") }
            .withTitle { it.containing("half \uD83D") }
        assertFailsWith<InvalidRequestException> {
            library.bookQuery.fetchToList(null) { t, q -> q.where(Library.bookConditions(t, criteria)) }
        }
        val fine = BookCriteria()
            .withTitle { it.startingWith("whole") }
            .withTitle { it.containing("😀") }
        val found = library.bookQuery.fetchToList(null) { t, q -> q.where(Library.bookConditions(t, fine)) }
        assertEquals(emptyList(), found)
    }

    // :: Past jOOQ: the insert by projection, on H2

    @Test
    fun anInsertByProjection_ofAGuardedContext_isRefusedBeforeItRuns_orHasItsFailureNamed() {
        assertTrue(library.couponQuery.insert(Coupon(code = "D1")))

        // the code is unique
        assertFailsWith<ConstraintViolationException> { library.couponQuery.insert(Coupon(code = "D1")) }
        // an author that does not exist
        assertFailsWith<ConstraintViolationException> {
            val orphan = Coupon(
                code = "D2",
                author = Author(id = 999L),
            )
            library.couponQuery.insert(orphan)
        }
        // a code longer than the column
        val tooLong = assertFailsWith<InvalidRequestException> { library.couponQuery.insert(Coupon(code = "x".repeat(21))) }
        assertFalse(tooLong is ConstraintViolationException, "$tooLong")
        // half of a pair
        assertFailsWith<InvalidRequestException> { library.couponQuery.insert(Coupon(code = "half \uD83D")) }

        assertEquals(1, plain.fetchCount(COUPON), "only the first went in")
    }
}
