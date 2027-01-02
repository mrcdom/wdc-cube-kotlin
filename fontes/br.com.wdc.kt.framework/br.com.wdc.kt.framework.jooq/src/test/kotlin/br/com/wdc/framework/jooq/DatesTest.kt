package br.com.wdc.framework.jooq

import br.com.wdc.framework.domain.criteria.ComparableCriterion
import br.com.wdc.framework.domain.criteria.Criteria
import br.com.wdc.framework.domain.criteria.Criterion
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.projection.PV
import br.com.wdc.framework.domain.projection.javaLocalDate
import br.com.wdc.framework.domain.repository.DistinctValues
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.jooq.Condition
import org.jooq.impl.DSL

/**
 * A DATE read as [LocalDate] (`addDay`), a TIMESTAMP as [LocalDateTime] (`addLdt`) and a TIME as [LocalTime]
 * (`addTim`), the same on each database. Subclasses pick the database.
 */
abstract class DatesTest(private val database: TestDatabase) {

    private lateinit var fixture: CatalogFixture
    private val query get() = fixture.catalog.titleQuery

    @BeforeTest
    fun setUp() {
        fixture = CatalogFixture(database)
    }

    private class DatedCriteria : Criteria {
        val released = ComparableCriterion<DatedCriteria, LocalDate>(this, "released")
        val signing = ComparableCriterion<DatedCriteria, LocalTime>(this, "signing")
        val catalogued = ComparableCriterion<DatedCriteria, LocalDateTime>(this, "catalogued")

        override fun criterions(): List<Criterion<*, *>> = listOf(released, signing, catalogued)

        fun conditions(t: TTitle): Condition = CriterionTranslator.and(
            listOf(
                CriterionTranslator.translate(t.RELEASED, released),
                CriterionTranslator.translate(t.SIGNING, signing),
                CriterionTranslator.translate(t.CATALOGUED, catalogued),
            )
        )

        fun conditions(t: TTitleByHand): Condition = CriterionTranslator.and(
            listOf(
                CriterionTranslator.translate(t.RELEASED, released),
                CriterionTranslator.translate(t.CATALOGUED, catalogued),
            )
        )
    }

    private fun all(): List<Title> = query.fetchToList(null) { t, q -> q.orderBy(t.ID.asc()) }

    @Test
    fun aDateAndATimestamp_readBackExactly() {
        val titles = all()
        assertEquals(LocalDate.of(2020, 3, 1), titles[0].released)
        assertEquals(LocalDateTime.of(2020, 3, 1, 9, 30, 15, 1_000), titles[0].catalogued)
        assertEquals(LocalDateTime.of(2018, 11, 30, 9, 30, 15, 5_000), titles[4].catalogued)
        assertNull(titles[3].released)
        assertNull(titles[3].catalogued)
    }

    @Test
    fun aProjection_readsOnlyTheDate() {
        val titles = query.fetchToList(Title(id = 0, released = PV.javaLocalDate)) { t, q -> q.orderBy(t.ID.asc()) }
        assertEquals(LocalDate.of(2022, 1, 10), titles[1].released)
        assertNull(titles[1].catalogued)
        assertNull(titles[1].name)
    }

    @Test
    fun aComparableCriterionOfADay_comparesWithTheDateColumn() {
        val criteria = DatedCriteria().released.between(LocalDate.of(2018, 1, 1), LocalDate.of(2020, 3, 1))
        val titles = query.fetchToList(null) { t, q -> q.where(criteria.conditions(t)).orderBy(t.ID.asc()) }
        assertEquals(listOf<Long?>(1, 5, 6), titles.map { it.id })

        val after = DatedCriteria().released.gt(LocalDate.of(2020, 3, 1))
        assertEquals(1, query.fetchAndCount(null, { t, _ -> after.conditions(t) }, null, 0, 10).totalItems)
    }

    @Test
    fun fetchAndCount_readsTheDates() {
        val counted = query.fetchAndCount(null, Catalog.genre("poetry"), { t, _ -> listOf(t.RELEASED.asc()) }, 0, 1)
        assertEquals(2, counted.totalItems)
        assertEquals(LocalDate.of(2018, 11, 30), counted.items[0].released)
        assertEquals(LocalTime.of(12, 30, 15, 5_000), counted.items[0].signing)
        assertEquals(LocalDateTime.of(2018, 11, 30, 9, 30, 15, 5_000), counted.items[0].catalogued)
    }

    @Test
    fun distinctValues_refuseATimestamp() {
        // a timestamp has about as many values as rows; a day and a time do not
        assertFailsWith<InvalidRequestException> {
            query.distinctValues("catalogued", null, DistinctValues.Options.limit(10))
        }
    }

    @Test
    fun anAggregate_groupsByADateAndMeasuresItsMinAndMax() {
        val rows = query.aggregate(
            AggregateSpec<TTitle>()
                .groupBy("genre", "genre")
                .measure("oldest", Measure.min("released"))
                .measure("youngest", Measure.max("released"))
                .measure("lastCatalogued", Measure.max("catalogued"))
                .orderBy("genre")
        )
        val novels = rows[1]
        assertEquals("novel", novels["genre"])
        assertEquals(LocalDate.of(2017, 7, 15), novels.get("oldest", LocalDate::class))
        assertEquals(LocalDate.of(2020, 3, 1), novels.get("youngest", LocalDate::class))
        val lastCatalogued = novels.get("lastCatalogued", LocalDateTime::class)
        assertEquals(LocalDateTime.of(2020, 3, 1, 9, 30, 15, 1_000), lastCatalogued)

        val byDay = query.aggregate(
            AggregateSpec<TTitle>()
                .groupBy("released", "released")
                .measure("titles", Measure.count())
                .orderBy("released")
        )
        assertEquals(LocalDate.of(2017, 7, 15), byDay.first().get("released", LocalDate::class))
        assertNull(byDay.last()["released"])
    }

    @Test
    fun distinctValues_ofADate_areDays() {
        val values = query.distinctValues("released", Catalog.genre("novel"), DistinctValues.Options.limit(10))
        assertEquals(
            listOf<Any?>(LocalDate.of(2017, 7, 15), LocalDate.of(2019, 5, 5), LocalDate.of(2020, 3, 1)),
            values.values.map { it.value },
        )
    }

    @Test
    fun aTimeOfDay_readsBackExactly() {
        val titles = all()
        assertEquals(LocalTime.of(8, 30, 15, 1_000), titles[0].signing)
        assertEquals(LocalTime.of(13, 30, 15, 6_000), titles[5].signing)
        assertNull(titles[3].signing)

        val only = query.fetchToList(Title(id = 0, signing = LocalTime.MIN)) { t, q -> q.orderBy(t.ID.asc()) }
        assertEquals(LocalTime.of(9, 30, 15, 2_000), only[1].signing)
        assertNull(only[1].released)
    }

    @Test
    fun aComparableCriterionOfATime_comparesWithTheTimeColumn() {
        val criteria = DatedCriteria().signing.between(LocalTime.of(9, 0), LocalTime.of(12, 0))
        val titles = query.fetchToList(null) { t, q -> q.where(criteria.conditions(t)).orderBy(t.ID.asc()) }
        assertEquals(listOf<Long?>(2, 3), titles.map { it.id })

        val late = DatedCriteria().signing.ge(LocalTime.of(12, 0))
        val bySigning: JsonOrder<TTitle> = { t, _ -> listOf(t.SIGNING.asc()) }
        val counted = query.fetchAndCount(null, { t, _ -> late.conditions(t) }, bySigning, 0, 1)
        assertEquals(2, counted.totalItems)
        assertEquals(LocalTime.of(12, 30, 15, 5_000), counted.items[0].signing)
    }

    @Test
    fun anAggregateAndTheDistinctValues_readTimes() {
        val rows = query.aggregate(
            AggregateSpec<TTitle>()
                .groupBy("genre", "genre")
                .measure("first", Measure.min("signing"))
                .measure("last", Measure.max("signing"))
                .orderBy("genre")
        )
        val poetry = rows[2]
        assertEquals("poetry", poetry["genre"])
        assertEquals(LocalTime.of(9, 30, 15, 2_000), poetry.get("first", LocalTime::class))
        assertEquals(LocalTime.of(12, 30, 15, 5_000), poetry.get("last", LocalTime::class))

        val byTime = query.aggregate(
            AggregateSpec<TTitle>().groupBy("signing", "signing").measure("titles", Measure.count()).orderBy("signing")
        )
        assertEquals(LocalTime.of(8, 30, 15, 1_000), byTime.first().get("signing", LocalTime::class))

        val values = query.distinctValues("signing", Catalog.genre("poetry"), DistinctValues.Options.limit(10))
        assertEquals(
            listOf<Any?>(LocalTime.of(9, 30, 15, 2_000), LocalTime.of(12, 30, 15, 5_000)),
            values.values.map { it.value },
        )
    }

    @Test
    fun anInsert_writesTheDayTheWallClockTimeAndTheTime_asTheyAre() {
        val day = LocalDate.of(2026, 1, 15)
        val bean = Title(
            id = 7, name = "Noon", released = day, catalogued = day.atTime(23, 59, 59, 999_999_000),
            signing = LocalTime.of(0, 0, 0, 1_000),
        )
        insert(bean, Title(released = day, catalogued = LocalDateTime.MIN, signing = LocalTime.MIN))
        val read = query.fetchToList(null) { t, q -> q.where(t.ID.eq(7L)) }.single()
        assertEquals(day, read.released)
        assertEquals(day.atTime(23, 59, 59, 999_999_000), read.catalogued)
        assertEquals(LocalTime.of(0, 0, 0, 1_000), read.signing)
    }

    // :: What an insert writes

    /** A title's insert, as its repository would list it, through the guard ([guarded]). */
    private fun insert(bean: Title, projection: Title?) = NewColumns(guarded, TITLE, bean, projection)
        .put(TITLE.ID, bean.id)
        .set(TITLE.NAME, Title::name)
        .set(TITLE.RELEASED, Title::released)
        .set(TITLE.CATALOGUED, Title::catalogued)
        .set(TITLE.SIGNING, Title::signing)
        // an instant kept in UTC, as the mapping's addUtc reads it
        .set(TITLE.STOCKED, Title::stocked) { it?.withOffsetSameInstant(ZoneOffset.UTC)?.toLocalDateTime() }
        .execute()

    private fun insertAndRead(bean: Title, projection: Title): Title {
        insert(bean, projection)
        return query.fetchToList(null) { t, q -> q.where(t.ID.eq(bean.id)) }.single()
    }

    private val dated = Title(catalogued = LocalDateTime.MIN, signing = LocalTime.MIN)

    @Test
    fun anInsert_cutsToTheMicrosecond_neverRoundingUp() {
        val read = insertAndRead(
            Title(
                id = 8, catalogued = LocalDateTime.of(2026, 1, 15, 10, 0, 0, 123_456_789),
                signing = LocalTime.of(10, 0, 0, 123_456_789),
            ),
            dated,
        )
        assertEquals(LocalDateTime.of(2026, 1, 15, 10, 0, 0, 123_456_000), read.catalogued)
        assertEquals(LocalTime.of(10, 0, 0, 123_456_000), read.signing)

        // rounded, the last instant of year 9999 would be year 10000, and the last of a day 24:00:00: no reader
        // would parse the row back
        val last = insertAndRead(
            Title(
                id = 9, catalogued = LocalDateTime.of(9999, 12, 31, 23, 59, 59, 999_999_999),
                signing = LocalTime.of(23, 59, 59, 999_999_900),
            ),
            dated,
        )
        assertEquals(LocalDateTime.of(9999, 12, 31, 23, 59, 59, 999_999_000), last.catalogued)
        assertEquals(LocalTime.of(23, 59, 59, 999_999_000), last.signing)
        assertEquals(8, all().size)
    }

    @Test
    fun anInsert_refusesAYearOutOfOneTo9999() {
        for (year in listOf(0, 10_000)) {
            val e = assertFailsWith<InvalidRequestException> {
                insert(Title(id = 10, catalogued = LocalDateTime.of(year, 1, 1, 0, 0)), dated)
            }
            assertTrue(e.message!!.contains("out of the years 1 to 9999"), e.message)
        }
    }

    @Test
    fun aWallClockTimeInADaylightSavingGap_isWrittenAsItIs() = inBerlin {
        val gap = BERLIN_GAP
        val read = insertAndRead(Title(id = 11, catalogued = gap), dated)
        assertEquals(gap, read.catalogued)
        // through the criteria, an equality, a set and a range
        for (criteria in listOf(
            DatedCriteria().catalogued.eq(gap),
            DatedCriteria().catalogued.isIn(listOf(gap)),
            DatedCriteria().catalogued.between(gap, gap.plusMinutes(1)),
        )) {
            val found = query.fetchToList(null) { t, q -> q.where(criteria.conditions(t)) }
            assertEquals(listOf<Long?>(11), found.map { it.id })
        }
        // a condition written by hand over a generated column binds as the column does
        val byHand = query.fetchToList(null) { t, q -> q.where(t.CATALOGUED.eq(gap)) }
        assertEquals(listOf<Long?>(11), byHand.map { it.id })
        // and so does jOOQ's own reading of the column
        assertEquals(gap, fixture.dsl.select(TITLE.CATALOGUED).from(TITLE).where(TITLE.ID.eq(11L)).fetchOne()!!.value1())
        // an aggregate reads it back as it is
        val latest = query.aggregate(AggregateSpec<TTitle>().measure("latest", Measure.max("catalogued")))
        assertEquals(gap, latest.single().get("latest", LocalDateTime::class))
    }

    // :: A column that keeps fewer digits than the microsecond: a write is cut at them, a comparison is not

    private val guarded by lazy { DSL.using(fixture.dsl.configuration().derive(DataGuard())) }

    /** The last second of 2026-12-30, and seven tenths of it: what a `TIMESTAMP(0)` would round into the next day. */
    private val lastSecond = LocalDateTime.of(2026, 12, 30, 23, 59, 59, 700_000_000)

    private fun visitRead(id: Long) = guarded.select(VISIT.ARRIVED, VISIT.CLOSES).from(VISIT).where(VISIT.ID.eq(id)).fetchOne()!!

    @Test
    fun aComparison_isMadeWithTheWholeValue_notCutAtTheColumnsDigits() {
        val ten = LocalDateTime.of(2026, 12, 30, 10, 0)
        guarded.insertInto(VISIT).set(VISIT.ID, 1L).set(VISIT.ARRIVED, ten).execute()
        val halfPast = ten.plusNanos(500_000_000)

        // cut at the second, 10:00:00.5 would be 10:00:00, and each of these would answer the other way
        assertEquals(0, guarded.fetchCount(VISIT, VISIT.ARRIVED.ge(halfPast)), ">=")
        assertEquals(1, guarded.fetchCount(VISIT, VISIT.ARRIVED.lt(halfPast)), "<")
        assertEquals(0, guarded.fetchCount(VISIT, VISIT.ARRIVED.eq(halfPast)), "=")
        assertEquals(1, guarded.fetchCount(VISIT, VISIT.ARRIVED.ne(halfPast)), "<>")
        assertEquals(0, guarded.fetchCount(VISIT, VISIT.ARRIVED.`in`(halfPast, ten.plusSeconds(1))), "IN")
        // through the mapping, as a repository asks it
        val found = fixture.catalog.visitQuery.fetchToList(null) { t, q -> q.where(t.ARRIVED.ge(halfPast)) }
        assertEquals(emptyList(), found.map { it.id })
    }

    @Test
    fun newColumns_cutsAMomentAndATimeAtTheirColumnsDigits_neverRoundingIntoTheNextDay() {
        val visit = Visit(id = 2, arrived = lastSecond, closes = LocalTime.MAX)
        val inserted = NewColumns(guarded, VISIT, visit, null)
            .put(VISIT.ID, visit.id)
            .set(VISIT.ARRIVED, Visit::arrived)
            .set(VISIT.CLOSES, Visit::closes)
            .execute()
        assertEquals(1, inserted)

        val row = visitRead(2)
        assertEquals(LocalDateTime.of(2026, 12, 30, 23, 59, 59), row.value1(), "the same day, at its last second")
        assertEquals(LocalTime.of(23, 59, 59, 999_000_000), row.value2())
        // what was asked to be written is not what the row holds: a comparison with it does not find the row
        assertEquals(0, guarded.fetchCount(VISIT, VISIT.ARRIVED.eq(lastSecond)))
        assertEquals(1, guarded.fetchCount(VISIT, VISIT.ARRIVED.eq(LocalDateTime.of(2026, 12, 30, 23, 59, 59))))
    }

    @Test
    fun aWriteByHand_isCutAtTheColumnsDigits_throughDataGuardCut() {
        guarded.insertInto(VISIT)
            .set(VISIT.ID, 3L)
            .set(VISIT.ARRIVED, DataGuard.cut(lastSecond, VISIT.ARRIVED))
            .set(VISIT.CLOSES, DataGuard.cut(LocalTime.MAX, VISIT.CLOSES))
            .execute()

        val row = visitRead(3)
        assertEquals(LocalDateTime.of(2026, 12, 30, 23, 59, 59), row.value1(), "the same day, at its last second")
        assertEquals(LocalTime.of(23, 59, 59, 999_000_000), row.value2())
    }

    @Test
    fun theFirstDay_isWrittenAndReadAsItIs() {
        // counted in the Julian calendar, as java.sql.Date counts it, 0001-01-01 would come back as 0000-12-29
        val first = LocalDate.of(1, 1, 1)
        val read = insertAndRead(Title(id = 13, released = first), Title(released = LocalDate.MIN))
        assertEquals(first, read.released)
        assertEquals(first, fixture.dsl.select(TITLE.RELEASED).from(TITLE).where(TITLE.ID.eq(13L)).fetchOne()!!.value1())

        val criteria = DatedCriteria().released.eq(first)
        assertEquals(listOf<Long?>(13), query.fetchToList(null) { t, q -> q.where(criteria.conditions(t)) }.map { it.id })
        val before = DatedCriteria().released.lt(LocalDate.of(1, 1, 2))
        assertEquals(listOf<Long?>(13), query.fetchToList(null) { t, q -> q.where(before.conditions(t)) }.map { it.id })
        val oldest = query.aggregate(AggregateSpec<TTitle>().measure("oldest", Measure.min("released")))
        assertEquals(first, oldest.single().get("oldest", LocalDate::class))
    }

    // :: A table declared by hand: its dates bound through Zoneless.of

    @Test
    fun aTableDeclaredByHand_writesAndReadsItsDatesAsTheyAre() = inBerlin {
        val byHand = fixture.catalog.byHandQuery
        val first = LocalDate.of(1, 1, 1)
        val bean = Title(id = 14, released = first, catalogued = BERLIN_GAP)
        NewColumns(guarded, TITLE_BY_HAND, bean, null)
            .put(TITLE_BY_HAND.ID, bean.id)
            .set(TITLE_BY_HAND.RELEASED, Title::released)
            .set(TITLE_BY_HAND.CATALOGUED, Title::catalogued)
            .execute()
        val read = byHand.fetchToList(null) { t, q -> q.where(t.ID.eq(14L)) }.single()
        assertEquals(first, read.released)
        assertEquals(BERLIN_GAP, read.catalogued)

        // the criteria and the aggregates take the column through Zoneless.of
        for (criteria in listOf(
            DatedCriteria().released.eq(first),
            DatedCriteria().released.lt(LocalDate.of(1, 1, 2)),
            DatedCriteria().catalogued.eq(BERLIN_GAP),
            DatedCriteria().catalogued.isIn(listOf(BERLIN_GAP)),
        )) {
            val found = byHand.fetchToList(null) { t, q -> q.where(criteria.conditions(t)) }
            assertEquals(listOf<Long?>(14), found.map { it.id })
        }
        val extremes = byHand.aggregate(
            AggregateSpec<TTitleByHand>()
                .measure("oldest", Measure.min("released"))
                .measure("latest", Measure.max("catalogued"))
        ).single()
        assertEquals(first, extremes.get("oldest", LocalDate::class))
        assertEquals(BERLIN_GAP, extremes.get("latest", LocalDateTime::class))

        // a condition written by hand: the column through Zoneless.of, or the value through Zoneless.value
        val t = TITLE_BY_HAND
        assertEquals(1, fixture.dsl.fetchCount(t, Zoneless.of(t.CATALOGUED).eq(BERLIN_GAP)))
        assertEquals(1, fixture.dsl.fetchCount(t, t.CATALOGUED.eq(Zoneless.value(BERLIN_GAP))))
        assertEquals(1, fixture.dsl.fetchCount(t, t.RELEASED.eq(Zoneless.value(first))))
    }

    // :: An instant kept in UTC, and a relation keyed by a day and a time

    @Test
    fun addUtc_readsBackInUtc_anInstantWrittenInUtc() {
        val dated = fixture.catalog.datedQuery
        val atNoonInSaoPaulo = OffsetDateTime.of(2026, 1, 15, 12, 0, 0, 0, ZoneOffset.ofHours(-3))
        insert(Title(id = 12, stocked = atNoonInSaoPaulo), Title(stocked = OffsetDateTime.MIN))
        val column = fixture.dsl.select(TITLE.STOCKED).from(TITLE).where(TITLE.ID.eq(12L)).fetchOne()!!.value1()
        assertEquals(LocalDateTime.of(2026, 1, 15, 15, 0), column)
        val read = dated.fetchToList(null) { t, q -> q.where(t.ID.eq(12L)) }.single()
        assertEquals(atNoonInSaoPaulo.withOffsetSameInstant(ZoneOffset.UTC), read.stocked)
    }

    @Test
    fun aRelationKeyedByADayAndATime_isReadFromTheRow() {
        val dated = fixture.catalog.datedQuery
        val keyOnly = Title(id = 0, sameDay = Title(released = LocalDate.MIN, signing = LocalTime.MIN))
        val byId: JsonContextWhereClause<TTitle> = { t, q, _ -> q.orderBy(t.ID.asc()) }
        // only the key: no subquery, the values come from the row's own columns
        assertFalse(Regex("(?i)\\(\\s*select").containsMatchIn(dated.select(keyOnly, byId).sql))
        val titles = dated.fetchToList(keyOnly, byId)
        assertEquals(LocalDate.of(2020, 3, 1), titles[0].sameDay!!.released)
        assertEquals(LocalTime.of(8, 30, 15, 1_000), titles[0].sameDay!!.signing)
        // the row has no day: its key names no row, so there is no bean, as the subquery would find none
        assertNull(titles[3].sameDay)

        // beyond the key, the other side is read
        val withId = Title(id = 0, sameDay = Title(id = 0, released = LocalDate.MIN, signing = LocalTime.MIN))
        assertEquals(6L, dated.fetchToList(withId, byId)[5].sameDay!!.id)
    }
}

class H2DatesTest : DatesTest(TestDatabase.h2())

class PostgresDatesTest : DatesTest(TestDatabase.postgres())
