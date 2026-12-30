package br.com.wdc.framework.jooq

import br.com.wdc.framework.domain.criteria.Criteria
import br.com.wdc.framework.domain.criteria.Criterion
import br.com.wdc.framework.domain.criteria.TextCriterion
import br.com.wdc.framework.domain.repository.QueryAmbient
import java.math.BigDecimal
import java.time.LocalDate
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
// a translated name, a city to search folded, a genre to group by, a publisher joined on demand.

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
    val RELEASED: TableField<Record, LocalDate?> = createField(DSL.name("RELEASED"), SQLDataType.LOCALDATE, this)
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

val TITLE = TTitle()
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
    /** The publisher's name: a column of a join on demand. */
    var publisherName: String? = null,
)

class TitleCriteria : Criteria {
    val name = TextCriterion(this, "name")
    val city = TextCriterion(this, "city")
    val genre = TextCriterion(this, "genre")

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
        .addStr("publisherName", { it.publisherName }, { b, v -> b.publisherName = v }) { t, ctx ->
            ctx.join(t, BY_PUBLISHER).NAME
        }
        .build()

    companion object {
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
