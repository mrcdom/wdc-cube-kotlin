package br.com.wdc.framework.jooq

import br.com.wdc.framework.domain.criteria.Criteria
import br.com.wdc.framework.domain.criteria.Words
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.repository.DistinctValues
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.jooq.DSLContext
import org.jooq.SQLDialect
import org.jooq.conf.StatementType
import org.jooq.impl.DSL

/**
 * The persistence a repository relies on, the same on each database: a slice and its total, the ambient of a query,
 * folded text and words, aggregates, a field's values and joins on demand. Subclasses pick the database.
 */
abstract class PersistenceParityTest(private val database: TestDatabase) {

    private lateinit var dsl: DSLContext
    private lateinit var catalog: Catalog
    private val query get() = catalog.titleQuery

    @BeforeTest
    fun setUp() {
        dsl = DSL.using(TransactionAwareConnectionProvider(database.dataSource), database.dialect, database.settings)
        database.dataSource.connection.use { connection ->
            FoldedText.migration(connection).steps().forEach { it.work() }
        }
        listOf(
            "DROP TABLE IF EXISTS TITLE",
            "DROP TABLE IF EXISTS PUBLISHER",
            "CREATE TABLE PUBLISHER (ID BIGINT PRIMARY KEY, NAME VARCHAR(100))",
            """CREATE TABLE TITLE (ID BIGINT PRIMARY KEY, NAME VARCHAR(2000), NAME_PT VARCHAR(100), GENRE VARCHAR(30),
               CITY VARCHAR(60), PRICE NUMERIC(10,2), COPIES INT, RELEASED DATE, PUBLISHER_ID BIGINT)""",
        ).forEach { dsl.execute(it) }
        database.dataSource.connection.use { connection ->
            FoldedText.foldIndex(connection, "IX_TITLE_CITY_FOLD", "TITLE", "CITY").work()
            FoldedText.wordsIndex(connection, "IX_TITLE_NAME_WORDS", "TITLE", "NAME").work()
        }
        catalog = Catalog { dsl }

        publisher(1, "Zélia Books")
        publisher(2, "Ana Press")
        publisher(3, "Bruno House")
        title(1, "Dawn", "", "novel", "São Paulo", "30.50", 5, "2020-03-01", 1)
        title(2, "The Mirror", "O Espelho", "poetry", "SÃO PAULO", "4.20", 3, "2022-01-10", 2)
        title(3, "Farmácia São José", null, "novel", "Sorocaba", "12.00", 8, "2017-07-15", 2)
        title(4, "Foam", "Espuma", "essay", null, "0.10", 1, null, 3)
        title(5, "Straße", null, "poetry", "São José dos Campos", "5.75", 7, "2018-11-30", null)
        title(6, "Thor", null, "novel", "Santos", "25.00", null, "2019-05-05", 1)
    }

    private fun publisher(id: Long, name: String) {
        dsl.insertInto(PUBLISHER).set(PUBLISHER.ID, id).set(PUBLISHER.NAME, name).execute()
    }

    private fun title(
        id: Long, name: String, namePt: String?, genre: String, city: String?, price: String, copies: Int?,
        released: String?, publisher: Long?,
    ) {
        dsl.insertInto(TITLE)
            .set(TITLE.ID, id).set(TITLE.NAME, name).set(TITLE.NAME_PT, namePt).set(TITLE.GENRE, genre)
            .set(TITLE.CITY, city).set(TITLE.PRICE, BigDecimal(price)).set(TITLE.COPIES, copies)
            .set(TITLE.RELEASED, released?.let(LocalDate::parse)).set(TITLE.PUBLISHER_ID, publisher)
            .execute()
    }

    private fun names(titles: List<Title>) = titles.map { it.name }

    private val byId: JsonOrder<TTitle> = { t, _ -> listOf(t.ID.asc()) }

    // :: A slice and its total

    @Test
    fun fetchAndCount_answersTheSliceAndTheTotal() {
        val counted = query.fetchAndCount(null, { _, _ -> DSL.noCondition() }, byId, offset = 2, limit = 2)
        assertEquals(listOf<String?>("Farmácia São José", "Foam"), names(counted.items))
        assertEquals(6, counted.totalItems)
    }

    @Test
    fun fetchAndCount_pastTheLastRow_stillCounts() {
        val counted = query.fetchAndCount(null, Catalog.genre("novel"), byId, offset = 10, limit = 5)
        assertTrue(counted.items.isEmpty())
        assertEquals(3, counted.totalItems)
    }

    @Test
    fun fetchAndCount_noneMatch_isZero() {
        val counted = query.fetchAndCount(null, Catalog.genre("drama"), null)
        assertTrue(counted.items.isEmpty())
        assertEquals(0, counted.totalItems)
    }

    @Test
    fun fetchAndCount_withAJoinInTheConditions_countsWhatTheSliceSelects() {
        val counted = query.fetchAndCount(
            prjBean = null,
            where = { t, ctx -> ctx.join(t, Catalog.BY_PUBLISHER).NAME.eq("Zélia Books") },
            order = byId,
            limit = 1,
        )
        assertEquals(listOf<String?>("Dawn"), names(counted.items))
        assertEquals(2, counted.totalItems)
        val byZelia: JsonConditions<TTitle> = { t, ctx -> ctx.join(t, Catalog.BY_PUBLISHER).NAME.eq("Zélia Books") }
        val rest = query.fetchAndCount(null, byZelia, byId, offset = 1)
        assertEquals(listOf<String?>("Thor"), names(rest.items))
        assertEquals(2, rest.totalItems)
    }

    // :: The ambient of a query

    @Test
    fun ambient_readsTheTranslatedColumn() {
        val titles = query.withAmbient(CatalogAmbient("pt-BR")).fetchToList(null) { t, q, _ -> q.orderBy(t.ID.asc()) }
        // an empty translation falls back to the default
        assertEquals(
            listOf<String?>("Dawn", "O Espelho", "Farmácia São José", "Espuma", "Straße", "Thor"),
            names(titles),
        )
        val english = query.withAmbient(CatalogAmbient("en-US")).fetchToList(null) { t, q, _ -> q.orderBy(t.ID.asc()) }
        assertEquals("The Mirror", english[1].name)
    }

    @Test
    fun ambient_reachesTheConditionsAndTheOrder() {
        val counted = query.withAmbient(CatalogAmbient("pt-BR")).fetchAndCount(
            prjBean = null,
            where = { t, ctx -> Catalog.translatedName(t, ctx).like("E%") },
            order = { t, ctx -> listOf(Catalog.translatedName(t, ctx).asc()) },
        )
        assertEquals(listOf<String?>("Espuma"), names(counted.items))
    }

    @Test
    fun ambient_readWithoutOne_isRefused() {
        val e = assertFailsWith<IllegalStateException> {
            query.fetchAndCount(null, { t, ctx -> Catalog.translatedName(t, ctx).isNotNull }, null)
        }
        assertTrue(e.message!!.contains("without one"), e.message)
    }

    @Test
    fun ambient_ofAnotherType_isRefused() {
        val other = object : br.com.wdc.framework.domain.repository.QueryAmbient {}
        val e = assertFailsWith<IllegalStateException> {
            query.withAmbient(other).fetchToList(null) { _, _, _ -> }
        }
        assertTrue(e.message!!.contains(CatalogAmbient::class.qualifiedName!!), e.message)
    }

    @Test
    fun insert_leavesAContextReadFieldOut() {
        val bean = Title(id = 7, name = "Dusk", genre = "novel", city = "Santos")
        assertTrue(query.insert(bean, Title(id = 0, name = "", genre = "", city = "")))
        // the name is read in the query's context (the ambient's language): an expression, never written
        val stored = dsl.select(TITLE.NAME, TITLE.GENRE).from(TITLE).where(TITLE.ID.eq(7L)).fetchOne()!!
        assertNull(stored.value1())
        assertEquals("novel", stored.value2())
    }

    // :: Folded text and words

    private fun cities(criteria: TitleCriteria): List<String?> =
        query.fetchToList(null) { t, q -> q.where(criteria.conditions(t)).orderBy(t.ID.asc()) }.map { it.city }

    @Test
    fun folded_matchesWithAccentsAndCaseAside() {
        assertEquals(
            listOf<String?>("São Paulo", "SÃO PAULO", "São José dos Campos"),
            cities(TitleCriteria().city.containingFolded("sao")),
        )
        val startingWith = TitleCriteria().city.startingWithFolded("SÃO P")
        assertEquals(listOf<String?>("São Paulo", "SÃO PAULO"), cities(startingWith))
        assertEquals(listOf<String?>("São José dos Campos"), cities(TitleCriteria().city.flike("%jose%")))
    }

    @Test
    fun folded_keepsTheWildcardsOfTheValueLiteral() {
        assertTrue(cities(TitleCriteria().city.containingFolded("%")).isEmpty())
    }

    @Test
    fun matchingWords_eachWordStartsSomeWord() {
        val found = TitleCriteria().name.matchingWords("sao farm")
        val rows = query.fetchToList(null) { t, q -> q.where(found.conditions(t)) }
        assertEquals(listOf<String?>("Farmácia São José"), names(rows))
        val none = TitleCriteria().name.matchingWords("arm")
        assertTrue(query.fetchToList(null) { t, q -> q.where(none.conditions(t)) }.isEmpty())
        // a text with no word adds no request
        assertFalse(TitleCriteria().name.matchingWords(" .. ").name.isSet())
    }

    @Test
    fun matchingWords_leavesOutTheWordsOfMaxWordCharactersOrMore_onEveryDatabase() {
        val long = "a".repeat(Words.MAX_WORD)
        val justUnder = "b".repeat(Words.MAX_WORD - 1)
        // code points, not UTF-16 units: 300 letters of Deseret are 600 units, and stay a word
        val supplementary = "\uD801\uDC28".repeat(300)
        title(7, "Hash $long $justUnder $supplementary", null, "essay", null, "1.00", 1, null, null)
        fun found(text: String): List<String?> {
            val criteria = TitleCriteria().name.matchingWords(text)
            return query.fetchToList(null) { t, q -> q.where(criteria.conditions(t)) }.map { it.name?.take(4) }
        }
        assertEquals(listOf<String?>("Hash"), found("hash"))
        assertEquals(listOf<String?>("Hash"), found("bbb"))
        assertEquals(listOf<String?>("Hash"), found("\uD801\uDC00\uD801\uDC00"))
        // the long word is not in the row's words, so its prefix finds nothing
        assertEquals(emptyList(), found("aaa"))
        // a query made only of long words asks for no word, and matches nothing
        assertEquals(emptyList(), found(long))
        assertEquals(emptyList(), found("$long ${"c".repeat(Words.MAX_WORD + 3)}"))
        // a long word beside a short one: the short one alone is asked for
        assertEquals(listOf<String?>("Hash"), found("$long hash"))
    }

    private fun assertSameFold(chunk: String) =
        assertEquals(Words.fold(chunk), foldedByTheDatabase(chunk), "from U+" + chunk.codePointAt(0).toString(16))

    @Test
    fun fold_onTheDatabase_isTheRuleOfWords() {
        val samples = listOf(
            "Farmácia São José", "ÆØÅ æøå", "Straße ẞ", "Œuvre", "Łódź", "Þór", "İstanbul ıi", "ΣΊΣΥΦΟΣ",
            "Ǆemal", "ﬁne", "Ångström", "Crème Brûlée",
            // cased letters past the BMP: Deseret, Osage, Adlam; and a combining mark past it
            "\uD801\uDC00\uD801\uDC28", "\uD801\uDCB0\uD801\uDCD8", "\uD83A\uDD00\uD83A\uDD22",
            "a\uD834\uDD65b",
        )
        for (text in samples) {
            assertEquals(Words.fold(text), foldedByTheDatabase(text), text)
        }
        if (database.dialect == SQLDialect.POSTGRES) {
            // every code point of the BMP the JVM knows, in texts of a thousand, the same in SQL as in the rule (past
            // the BMP, the samples above only)
            val text = StringBuilder()
            for (cp in 1..0xFFFF) {
                val surrogate = cp in Character.MIN_SURROGATE.code..Character.MAX_SURROGATE.code
                if (surrogate || !Character.isDefined(cp)) continue
                text.appendCodePoint(cp).append(' ')
                if (text.length > 2000 || cp == 0xFFFF) {
                    val chunk = text.toString()
                    assertSameFold(chunk)
                    text.setLength(0)
                }
            }
            if (text.isNotEmpty()) {
                val chunk = text.toString()
                assertSameFold(chunk)
            }
        }
    }

    private fun foldedByTheDatabase(text: String): String? =
        dsl.select(CriterionTranslator.folded(DSL.`val`(text))).fetchOne()!!.value1()

    // :: Aggregates

    @Test
    fun aggregate_groupsWithMeasuresInTheirOrder() {
        val rows = query.aggregate(
            AggregateSpec<TTitle>()
                .groupBy("genre", "genre")
                .measure("titles", Measure.count())
                .measure("price", Measure.sum("price"))
                .measure("meanCopies", Measure.avg<TTitle>("copies").withScale(1))
                .measure("dearest", Measure.max("price"))
                .measure("cities", Measure.countDistinct("city"))
                .measure("stocked", Measure.count<TTitle>().filtered { t, _ -> t.COPIES.ge(5) })
                .measure("firstName", Measure.first("name", "id"))
                .orderBy("titles", desc = true)
        )
        assertEquals(3, rows.size)
        val novel = rows[0]
        assertEquals("novel", novel["genre"])
        assertEquals(3L, novel["titles"])
        assertEquals(0, BigDecimal("67.50").compareTo(novel.get("price", BigDecimal::class)))
        assertEquals(0, BigDecimal("6.5").compareTo(novel.get("meanCopies", BigDecimal::class)))
        assertEquals(0, BigDecimal("30.50").compareTo(novel.get("dearest", BigDecimal::class)))
        assertEquals(3L, novel["cities"])
        assertEquals(2L, novel["stocked"])
        assertEquals("Dawn", novel["firstName"])
        // the order asked for, then the keys: poetry (2) before essay (1)
        assertEquals("poetry", rows[1]["genre"])
        assertEquals("essay", rows[2]["genre"])
    }

    @Test
    fun aggregate_withoutKeys_isOneRow_evenOverNoRow() {
        val rows = query.aggregate(
            AggregateSpec<TTitle>()
                .measure("titles", Measure.count())
                .measure("price", Measure.sum("price"))
                .where(Catalog.genre("drama"))
        )
        assertEquals(1, rows.size)
        assertEquals(0L, rows[0]["titles"])
        assertNull(rows[0]["price"])
    }

    @Test
    fun aggregate_overExpressions_withHavingAndLimit() {
        val rows = query.aggregate(
            AggregateSpec<TTitle>()
                .groupBy("dear") { t, _ ->
                    DSL.`when`(t.PRICE.ge(BigDecimal("10")), DSL.inline("dear")).otherwise(DSL.inline("cheap"))
                }
                .measure("total", Measure.sumOf("copies", "publisherId"))
                .measure("titles", Measure.count())
                .having { values -> DSL.field("{0}", Long::class.java, values["titles"]).gt(1L) }
                .orderBy("dear", desc = true)
                .limit(1)
        )
        assertEquals(1, rows.size)
        assertEquals("dear", rows[0]["dear"])
        // copies 5 + 8 + (none), publishers 1 + 2 + 1
        assertEquals(17L, rows[0]["total"])
    }

    @Test
    fun aggregate_overAKeyWithBoundValues() {
        // DSL.val, not DSL.inline: the key goes with its values written in, the same expression in SELECT and GROUP BY
        val rows = query.aggregate(
            AggregateSpec<TTitle>()
                .groupBy("dear") { t, _ ->
                    DSL.`when`(t.PRICE.ge(DSL.`val`(BigDecimal("10"))), DSL.`val`("dear")).otherwise(DSL.`val`("cheap"))
                }
                .measure("titles", Measure.count())
        )
        assertEquals(listOf("cheap:3", "dear:3"), rows.map { "${it["dear"]}:${it["titles"]}" })
        // the application's settings stay as they were
        assertNotEquals(StatementType.STATIC_STATEMENT, dsl.settings().statementType)
    }

    @Test
    fun aggregate_per_isATopNWithinEachGroup() {
        val rows = query.aggregate(
            AggregateSpec<TTitle>()
                .groupBy("genre", "genre")
                .groupBy("name", "name")
                .measure("price", Measure.sum("price"))
                .orderBy("genre")
                .orderBy("price", desc = true)
                .limit(1)
                .per("genre")
        )
        assertEquals(listOf("essay:Foam", "novel:Dawn", "poetry:Straße"), rows.map { "${it["genre"]}:${it["name"]}" })
    }

    @Test
    fun aggregate_refusesWhatDoesNotHoldTogether() {
        assertFailsWith<InvalidRequestException> { query.aggregate(AggregateSpec<TTitle>().groupBy("x", "nope")) }
        assertFailsWith<InvalidRequestException> {
            AggregateSpec<TTitle>().groupBy("x", "name").measure("x", Measure.count())
        }
        assertFailsWith<InvalidRequestException> {
            query.aggregate(AggregateSpec<TTitle>().measure("n", Measure.count()).orderBy("other"))
        }
        assertFailsWith<InvalidRequestException> {
            query.aggregate(AggregateSpec<TTitle>().groupBy("g", "genre").measure("n", Measure.count()).per("g"))
        }
        assertFailsWith<InvalidRequestException> { Measure.count<TTitle>().withScale(2) }
    }

    @Test
    fun aggregate_refusesTheStatementsOwnNames_andNamesApartOnlyByCase() {
        for (reserved in listOf("agg_n", "agg_g", "agg_r", "AGG_N", "agg_total")) {
            assertFailsWith<InvalidRequestException>(reserved) {
                AggregateSpec<TTitle>().measure(reserved, Measure.count())
            }
        }
        assertFailsWith<InvalidRequestException> {
            AggregateSpec<TTitle>().groupBy("genre", "genre").measure("Genre", Measure.count())
        }
        assertFailsWith<InvalidRequestException> {
            AggregateSpec<TTitle>().measure("total", Measure.count()).measure("TOTAL", Measure.sum("price"))
        }
    }

    // :: A field's values

    @Test
    fun distinctValues_withTheirCounts_theBlankFirst() {
        val values = query.distinctValues("genre", null, DistinctValues.Options.limit(10))
        assertEquals(
            listOf(
                DistinctValues.Value("essay", 1), DistinctValues.Value("novel", 3), DistinctValues.Value("poetry", 2),
            ),
            values.values,
        )
        assertFalse(values.more)

        val cities = query.distinctValues("city", Catalog.genre("essay"), DistinctValues.Options.limit(10))
        assertEquals(listOf(DistinctValues.Value(null, 1)), cities.values)
    }

    @Test
    fun distinctValues_byText_exactThenStartThenAnywhere() {
        val values = query.distinctValues("city", null, DistinctValues.Options.limit(10).withText("sao paulo"))
        // both spellings fold the same, the exact text first
        assertEquals(listOf<Any?>("SÃO PAULO", "São Paulo"), values.values.map { it.value })
        val anywhere = query.distinctValues("city", null, DistinctValues.Options.limit(10).withText("jose"))
        assertEquals(listOf<Any?>("São José dos Campos"), anywhere.values.map { it.value })
    }

    @Test
    fun distinctValues_byAnAccentedText_inUpperCase() {
        val values = query.distinctValues("city", null, DistinctValues.Options.limit(10).withText("SÃO"))
        assertEquals(listOf<Any?>("São José dos Campos", "SÃO PAULO", "São Paulo"), values.values.map { it.value })
        val words = query.distinctValues("city", null, DistinctValues.Options.limit(10).withText("São J"))
        assertEquals(listOf<Any?>("São José dos Campos"), words.values.map { it.value })
    }

    @Test
    fun distinctValues_sayWhenTheyAreCut() {
        val values = query.distinctValues("city", null, DistinctValues.Options.limit(2).withBlank(false))
        assertEquals(2, values.values.size)
        assertTrue(values.more)
    }

    @Test
    fun distinctValues_labelled_inTheOrderOfTheLabels() {
        val values = query.distinctValues(
            "publisherId",
            Catalog.genre("novel"),
            DistinctValues.Options.limit(10).withBlank(false).withLabel("publisherName"),
        )
        assertEquals(
            listOf(DistinctValues.Value(2L, 1, "Ana Press"), DistinctValues.Value(1L, 2, "Zélia Books")),
            values.values,
        )
    }

    @Test
    fun distinctValues_refuseWhatDoesNotHoldTogether() {
        assertFailsWith<InvalidRequestException> { query.distinctValues("nope", null, DistinctValues.Options.limit(1)) }
        assertFailsWith<InvalidRequestException> {
            query.distinctValues("copies", null, DistinctValues.Options.limit(1).withText("1"))
        }
        assertFailsWith<InvalidRequestException> { query.distinctValues("city", null, DistinctValues.Options.limit(0)) }
    }

    @Test
    fun criteriaWithout_leavesTheNamedFieldOut_andKeepsTheRest() {
        val criteria = TitleCriteria().genre.eq("novel").city.containingFolded("sao")
        criteria.note = "kept"
        criteria.withAnyOf(listOf(TitleCriteria().name.eq("Dawn")))

        val without = Criteria.without(criteria, "city") { source ->
            TitleCriteria().withAnyOf(source.anyOf).also { it.note = source.note }
        }
        assertFalse(without.city.isSet())
        assertTrue(without.genre.isSet())
        assertEquals("kept", without.note)
        assertEquals(criteria.anyOf, without.anyOf)
        // the criteria itself does not change
        assertTrue(criteria.city.isSet())
        assertFailsWith<IllegalArgumentException> { Criteria.without(criteria, "nope") { TitleCriteria() } }

        // the novels' cities, the group's restriction (Dawn) kept
        val values = query.distinctValues("city", { t, _ -> without.conditions(t) }, DistinctValues.Options.limit(10))
        assertEquals(listOf(DistinctValues.Value("São Paulo", 1)), values.values)
    }

    // :: A join on demand

    @Test
    fun join_readsTheOtherTableOnlyWhereAsked_once() {
        val byPublisher: JsonContextWhereClause<TTitle> = { t, q, ctx ->
            q.orderBy(ctx.join(t, Catalog.BY_PUBLISHER).NAME.asc().nullsLast(), t.ID.asc())
        }
        val sql = query.select(query.newProjectionBean(), byPublisher).sql
        assertEquals(1, Regex("(?i)left outer join").findAll(sql).count(), sql)

        val titles = query.fetchToList(query.newProjectionBean(), byPublisher)
        assertEquals(
            listOf<String?>("The Mirror", "Farmácia São José", "Foam", "Dawn", "Thor", "Straße"),
            names(titles),
        )
        assertEquals("Zélia Books", titles[3].publisherName)
        assertNull(titles[5].publisherName)

        // the count asks for nothing of the publisher: its select joins nothing
        assertEquals(3, query.fetchAndCount(null, Catalog.genre("novel"), null).totalItems)
    }

    @Test
    fun join_inAnAggregate() {
        val rows = query.aggregate(
            AggregateSpec<TTitle>()
                .groupBy("publisher") { t, ctx -> ctx.join(t, Catalog.BY_PUBLISHER).NAME }
                .measure("titles", Measure.count())
        )
        assertEquals("Ana Press", rows.first()["publisher"])
        assertNull(rows.last()["publisher"])
    }

    @Test
    fun join_askedForATableNoSelectReads_isRefused() {
        val e = assertFailsWith<IllegalStateException> {
            query.fetchToList(null) { _, _, ctx -> ctx.join(TITLE.`as`("elsewhere"), Catalog.BY_PUBLISHER) }
        }
        assertTrue(e.message!!.contains("elsewhere"), e.message)
    }
}

class H2PersistenceParityTest : PersistenceParityTest(TestDatabase.h2())

class PostgresPersistenceParityTest : PersistenceParityTest(TestDatabase.postgres())
