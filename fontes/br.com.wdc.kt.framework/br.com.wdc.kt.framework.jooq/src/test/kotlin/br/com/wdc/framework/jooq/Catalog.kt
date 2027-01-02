package br.com.wdc.framework.jooq

import br.com.wdc.framework.domain.criteria.Criteria
import br.com.wdc.framework.domain.criteria.Criterion
import br.com.wdc.framework.domain.criteria.TextCriterion
import br.com.wdc.framework.domain.repository.QueryAmbient
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.util.TimeZone
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.Name
import org.jooq.Record
import org.jooq.Table
import org.jooq.TableField
import org.jooq.UniqueKey
import org.jooq.impl.DSL
import org.jooq.impl.Internal
import org.jooq.impl.SQLDataType
import org.jooq.impl.TableImpl

// A small catalog of titles and their publishers, for the persistence a repository relies on (PersistenceParityTest):
// a translated name, a city to search folded, a genre to group by, a publisher joined on demand; and the dates of a
// title (DatesTest): its release day, when it entered the catalog (a wall-clock time), the hour of its signing; and the
// visits to a signing, whose columns keep fewer digits than the microsecond. The tables are written as
// GenerateJooqSchema writes them: a DATE and a TIMESTAMP bound with no zone (Zoneless).

class TTitle(alias: Name = DSL.name("TITLE"), aliased: Table<Record>? = null) :
    TableImpl<Record>(alias, null, aliased) {
    val ID: TableField<Record, Long?> = createField(DSL.name("ID"), SQLDataType.BIGINT.nullable(false), this)
    val NAME: TableField<Record, String?> = createField(DSL.name("NAME"), SQLDataType.VARCHAR(100), this)

    /** The name in Portuguese; empty or null when there is no translation. */
    val NAME_PT: TableField<Record, String?> = createField(DSL.name("NAME_PT"), SQLDataType.VARCHAR(100), this)
    val GENRE: TableField<Record, String?> = createField(DSL.name("GENRE"), SQLDataType.VARCHAR(30), this)

    /** Where the title was printed. */
    val CITY: TableField<Record, String?> = createField(DSL.name("CITY"), SQLDataType.VARCHAR(60), this)
    val PRICE: TableField<Record, BigDecimal?> = createField(DSL.name("PRICE"), SQLDataType.NUMERIC(10, 2), this)
    val COPIES: TableField<Record, Int?> = createField(DSL.name("COPIES"), SQLDataType.INTEGER, this)
    val RELEASED: TableField<Record, LocalDate?> = createField(DSL.name("RELEASED"), SQLDataType.LOCALDATE, this, "", Zoneless.DayBinding())

    /** When the title entered the catalog: a wall-clock time, with no zone. */
    val CATALOGUED: TableField<Record, LocalDateTime?> =
        createField(DSL.name("CATALOGUED"), SQLDataType.LOCALDATETIME(6), this, "", Zoneless.WallClockBinding())

    /** The hour of the title's signing session. */
    val SIGNING: TableField<Record, LocalTime?> = createField(DSL.name("SIGNING"), SQLDataType.LOCALTIME(6), this)

    /** When the title was last stocked: an instant, kept in UTC. */
    val STOCKED: TableField<Record, LocalDateTime?> =
        createField(DSL.name("STOCKED"), SQLDataType.LOCALDATETIME(6), this, "", Zoneless.WallClockBinding())
    val PUBLISHER_ID: TableField<Record, Long?> = createField(DSL.name("PUBLISHER_ID"), SQLDataType.BIGINT, this)

    override fun getPrimaryKey(): UniqueKey<Record> =
        Internal.createUniqueKey(this, DSL.name("PK_TITLE"), arrayOf<TableField<Record, *>>(ID), true)

    override fun `as`(alias: String): TTitle = TTitle(DSL.name(alias), this)
}

class TPublisher(alias: Name = DSL.name("PUBLISHER"), aliased: Table<Record>? = null) :
    TableImpl<Record>(alias, null, aliased) {
    val ID: TableField<Record, Long?> = createField(DSL.name("ID"), SQLDataType.BIGINT.nullable(false), this)
    val NAME: TableField<Record, String?> = createField(DSL.name("NAME"), SQLDataType.VARCHAR(100), this)

    override fun getPrimaryKey(): UniqueKey<Record> =
        Internal.createUniqueKey(this, DSL.name("PK_PUBLISHER"), arrayOf<TableField<Record, *>>(ID), true)

    override fun `as`(alias: String): TPublisher = TPublisher(DSL.name(alias), this)
}

/**
 * The dates of [TTitle] in a table declared by hand with jOOQ's own types, as an application without the generator
 * would: what the mapping, the criteria, the aggregates and [ChangedColumns] bind through [Zoneless.of].
 */
class TTitleByHand(alias: Name = DSL.name("TITLE"), aliased: Table<Record>? = null) :
    TableImpl<Record>(alias, null, aliased) {
    val ID: TableField<Record, Long?> = createField(DSL.name("ID"), SQLDataType.BIGINT.nullable(false), this)
    val RELEASED: TableField<Record, LocalDate?> = createField(DSL.name("RELEASED"), SQLDataType.LOCALDATE, this)
    val CATALOGUED: TableField<Record, LocalDateTime?> =
        createField(DSL.name("CATALOGUED"), SQLDataType.LOCALDATETIME(6), this)

    override fun getPrimaryKey(): UniqueKey<Record> =
        Internal.createUniqueKey(this, DSL.name("PK_TITLE"), arrayOf<TableField<Record, *>>(ID), true)

    override fun `as`(alias: String): TTitleByHand = TTitleByHand(DSL.name(alias), this)
}

/**
 * A visit to a title's signing: when the visitor arrived, kept to the second (`TIMESTAMP(0)`), and when the desk
 * closes, to the millisecond (`TIME(3)`): columns that keep fewer digits than the microsecond, as generated.
 */
class TVisit(alias: Name = DSL.name("VISIT"), aliased: Table<Record>? = null) :
    TableImpl<Record>(alias, null, aliased) {
    val ID: TableField<Record, Long?> = createField(DSL.name("ID"), SQLDataType.BIGINT.nullable(false), this)
    val ARRIVED: TableField<Record, LocalDateTime?> =
        createField(DSL.name("ARRIVED"), SQLDataType.LOCALDATETIME(0), this, "", Zoneless.WallClockBinding())
    val CLOSES: TableField<Record, LocalTime?> = createField(DSL.name("CLOSES"), SQLDataType.LOCALTIME(3), this)

    override fun getPrimaryKey(): UniqueKey<Record> =
        Internal.createUniqueKey(this, DSL.name("PK_VISIT"), arrayOf<TableField<Record, *>>(ID), true)

    override fun `as`(alias: String): TVisit = TVisit(DSL.name(alias), this)
}

val TITLE = TTitle()
val TITLE_BY_HAND = TTitleByHand()
val VISIT = TVisit()
val PUBLISHER = TPublisher()

/** The language a query reads the translated names in. */
data class CatalogAmbient(val language: String) : QueryAmbient

class Title(
    var id: Long? = null,
    var name: String? = null,
    var genre: String? = null,
    var city: String? = null,
    var price: BigDecimal? = null,
    var copies: Int? = null,
    var publisherId: Long? = null,
    var released: LocalDate? = null,
    var catalogued: LocalDateTime? = null,
    var signing: LocalTime? = null,
    var stocked: OffsetDateTime? = null,
    /** A title released on the same day, with its signing hour: a relation keyed by a day and a time. */
    var sameDay: Title? = null,
    /** The publisher's name: a column of a join on demand. */
    var publisherName: String? = null,
)

class Visit(
    var id: Long? = null,
    var arrived: LocalDateTime? = null,
    var closes: LocalTime? = null,
)

class TitleCriteria : Criteria {
    val name = TextCriterion(this, "name")
    val city = TextCriterion(this, "city")
    val genre = TextCriterion(this, "genre")

    fun withName(condition: (TextCriterion<TitleCriteria>) -> Unit) = apply { condition(name) }
    fun withCity(condition: (TextCriterion<TitleCriteria>) -> Unit) = apply { condition(city) }
    fun withGenre(condition: (TextCriterion<TitleCriteria>) -> Unit) = apply { condition(genre) }

    /** A value that is no criterion field: a copy keeps it. */
    var note: String? = null

    override fun criterions(): List<Criterion<*, *>> = listOf(name, city, genre)

    override var anyOf: List<TitleCriteria> = emptyList()
        private set

    fun withAnyOf(groups: List<TitleCriteria>) = apply { anyOf = groups.toList() }

    fun conditions(t: TTitle): Condition = CriterionTranslator.and(
        listOf(
            CriterionTranslator.translate(t.NAME, name),
            CriterionTranslator.translate(t.CITY, city),
            CriterionTranslator.translate(t.GENRE, genre),
            CriterionTranslator.anyOf(anyOf) { it.conditions(t) },
        )
    )
}

/** The catalog's mapping, as a repository would declare it. */
class Catalog(private val dsl: () -> DSLContext) {

    val titleQuery: JsonQuery<Title, TTitle> = JsonQueryBuilder<Title, TTitle>()
        .setAlias("t").setBeanFactory(::Title).setTableFactory(TITLE::`as`).setDSLContextSupplier(dsl)
        .addI64("id", { it.id }, { b, v -> b.id = v }, { it.ID })
        // the name in the query's language, when the query was asked with one
        .addStr("name", { it.name }, { b, v -> b.name = v }) { t, ctx ->
            if (ctx.hasAmbient()) translatedName(t, ctx) else t.NAME
        }
        .addStr("genre", { it.genre }, { b, v -> b.genre = v }, { it.GENRE })
        .addStr("city", { it.city }, { b, v -> b.city = v }, { it.CITY })
        .addDec("price", { it.price }, { b, v -> b.price = v }, { it.PRICE })
        .addI32("copies", { it.copies }, { b, v -> b.copies = v }, { it.COPIES })
        .addI64("publisherId", { it.publisherId }, { b, v -> b.publisherId = v }, { it.PUBLISHER_ID })
        .addDay("released", { it.released }, { b, v -> b.released = v }, { it.RELEASED })
        .addLdt("catalogued", { it.catalogued }, { b, v -> b.catalogued = v }, { it.CATALOGUED })
        .addTim("signing", { it.signing }, { b, v -> b.signing = v }, { it.SIGNING })
        .addStr("publisherName", { it.publisherName }, { b, v -> b.publisherName = v }) { t, ctx ->
            ctx.join(t, BY_PUBLISHER).NAME
        }
        .build()

    /** The dated fields only, an instant in UTC among them, and a relation keyed by a day and a time. */
    val datedQuery: JsonQuery<Title, TTitle> = JsonQueryBuilder<Title, TTitle>()
        .setAlias("d").setBeanFactory(::Title).setTableFactory(TITLE::`as`).setDSLContextSupplier(dsl)
        .addI64("id", { it.id }, { b, v -> b.id = v }, { it.ID })
        .addDay("released", { it.released }, { b, v -> b.released = v }, { it.RELEASED })
        .addTim("signing", { it.signing }, { b, v -> b.signing = v }, { it.SIGNING })
        .addUtc("stocked", { it.stocked }, { b, v -> b.stocked = v }, { it.STOCKED })
        .lazy { qb ->
            qb.addBeanField(
                "sameDay", { it.sameDay }, { b, v -> b.sameDay = v }, dayQuery,
                { cq ->
                    cq.where().and(cq.childTable.RELEASED.eq(cq.superTable.RELEASED))
                        .and(cq.childTable.SIGNING.eq(cq.superTable.SIGNING))
                },
                { key -> key.addDay("released") { it.RELEASED }.addTim("signing") { it.SIGNING } },
            )
        }
        .build()

    /** The dates of [TTitleByHand], a table declared with jOOQ's own types. */
    val byHandQuery: JsonQuery<Title, TTitleByHand> = JsonQueryBuilder<Title, TTitleByHand>()
        .setAlias("h").setBeanFactory(::Title).setTableFactory(TITLE_BY_HAND::`as`).setDSLContextSupplier(dsl)
        .addI64("id", { it.id }, { b, v -> b.id = v }, { it.ID })
        .addDay("released", { it.released }, { b, v -> b.released = v }, { it.RELEASED })
        .addLdt("catalogued", { it.catalogued }, { b, v -> b.catalogued = v }, { it.CATALOGUED })
        .build()

    /** The visits, whose columns keep fewer digits than the microsecond. */
    val visitQuery: JsonQuery<Visit, TVisit> = JsonQueryBuilder<Visit, TVisit>()
        .setAlias("v").setBeanFactory(::Visit).setTableFactory(VISIT::`as`).setDSLContextSupplier(dsl)
        .addI64("id", { it.id }, { b, v -> b.id = v }, { it.ID })
        .addLdt("arrived", { it.arrived }, { b, v -> b.arrived = v }, { it.ARRIVED })
        .addTim("closes", { it.closes }, { b, v -> b.closes = v }, { it.CLOSES })
        .build()

    companion object {
        /** A day and its signing hour, the other side of [datedQuery]'s relation. */
        private val dayQuery: JsonQuery<Title, TTitle> = JsonQueryBuilder<Title, TTitle>()
            .setAlias("s").setBeanFactory(::Title).setTableFactory(TITLE::`as`)
            .addI64("id", { it.id }, { b, v -> b.id = v }, { it.ID })
            .addDay("released", { it.released }, { b, v -> b.released = v }, { it.RELEASED })
            .addTim("signing", { it.signing }, { b, v -> b.signing = v }, { it.SIGNING })
            .build()

        /** The publisher of the title's row, joined on demand. */
        val BY_PUBLISHER = JsonJoin<TTitle, TPublisher>("publisher") { t, _, alias ->
            val p = PUBLISHER.`as`(alias)
            JsonJoin.Spec(p, p.ID.eq(t.PUBLISHER_ID))
        }

        /** The name in the query's language: `COALESCE(NULLIF(NAME_PT, ''), NAME)` in pt-BR. */
        fun translatedName(t: TTitle, ctx: QueryContext): Field<String?> =
            if (ctx.ambient(CatalogAmbient::class).language == "pt-BR") {
                DSL.coalesce(DSL.nullif(t.NAME_PT, ""), t.NAME)
            } else {
                t.NAME
            }

        /** The titles of a genre, or every title. */
        fun genre(genre: String?): JsonConditions<TTitle> =
            { t, _ -> if (genre == null) DSL.noCondition() else t.GENRE.eq(genre) }
    }
}

/**
 * The catalog in a fresh schema of [database]: the folded-text functions and indexes, the two tables, and six titles
 * of three publishers. Each title released on a day entered the catalog that day at 09:30:15 and has its signing at
 * (7 + id):30:15, both with `id` microseconds.
 */
class CatalogFixture(val database: TestDatabase) {

    val dsl: DSLContext =
        DSL.using(TransactionAwareConnectionProvider(database.dataSource), database.dialect, database.settings)
    val catalog: Catalog

    init {
        database.dataSource.connection.use { connection ->
            FoldedText.migration(connection).steps().forEach { it.work() }
        }
        listOf(
            "DROP TABLE IF EXISTS VISIT",
            "DROP TABLE IF EXISTS TITLE",
            "DROP TABLE IF EXISTS PUBLISHER",
            "CREATE TABLE PUBLISHER (ID BIGINT PRIMARY KEY, NAME VARCHAR(100))",
            "CREATE TABLE VISIT (ID BIGINT PRIMARY KEY, ARRIVED TIMESTAMP(0), CLOSES TIME(3))",
            """CREATE TABLE TITLE (ID BIGINT PRIMARY KEY, NAME VARCHAR(2000), NAME_PT VARCHAR(100), GENRE VARCHAR(30),
               CITY VARCHAR(60), PRICE NUMERIC(10,2), COPIES INT, RELEASED DATE, PUBLISHER_ID BIGINT,
               CATALOGUED TIMESTAMP(6), SIGNING TIME(6), STOCKED TIMESTAMP(6))""",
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

    fun title(
        id: Long, name: String, namePt: String?, genre: String, city: String?, price: String, copies: Int?,
        released: String?, publisher: Long?,
    ) {
        val day = released?.let(LocalDate::parse)
        dsl.insertInto(TITLE)
            .set(TITLE.ID, id).set(TITLE.NAME, name).set(TITLE.NAME_PT, namePt).set(TITLE.GENRE, genre)
            .set(TITLE.CITY, city).set(TITLE.PRICE, BigDecimal(price)).set(TITLE.COPIES, copies)
            .set(TITLE.RELEASED, day).set(TITLE.PUBLISHER_ID, publisher)
            .set(TITLE.CATALOGUED, day?.let { cataloguedOf(id, it) })
            .set(TITLE.SIGNING, day?.let { signingOf(id) })
            .execute()
    }

    companion object {
        fun cataloguedOf(id: Long, day: LocalDate): LocalDateTime = day.atTime(9, 30, 15, id.toInt() * 1_000)

        fun signingOf(id: Long): LocalTime = LocalTime.of(7 + id.toInt(), 30, 15, id.toInt() * 1_000)
    }
}

/**
 * Runs [block] with the JVM's default zone set to Berlin, where `2026-03-29T02:30` does not exist (the clocks jump
 * from 02:00 to 03:00), and sets the zone back after it.
 */
fun <R> inBerlin(block: () -> R): R {
    val zone = TimeZone.getDefault()
    TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"))
    try {
        return block()
    } finally {
        TimeZone.setDefault(zone)
    }
}

/** A wall-clock time in Berlin's daylight-saving gap of 2026. */
val BERLIN_GAP: LocalDateTime = LocalDateTime.of(2026, 3, 29, 2, 30)
