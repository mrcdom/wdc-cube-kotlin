package br.com.wdc.framework.jooq

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant
import org.jooq.DSLContext
import org.jooq.impl.DSL

/**
 * A relation read through its key's shortcut (the projection asks only for the key) and through the subquery (it asks
 * for more) gives the same beans: none for a NULL key. Subclasses pick the database.
 */
abstract class RelationKeyTest(private val database: TestDatabase) {

    private lateinit var fixture: CatalogFixture
    private val dsl: DSLContext get() = fixture.dsl

    @BeforeTest
    fun setUp() {
        fixture = CatalogFixture(database)
    }

    class Publisher(var id: Long? = null, var name: String? = null)

    class Published(var id: Long? = null, var publisher: Publisher? = null)

    private val publisherQuery: JsonQuery<Publisher, TPublisher> = JsonQueryBuilder<Publisher, TPublisher>()
        .setAlias("p").setBeanFactory(::Publisher).setTableFactory(PUBLISHER::`as`)
        .addI64("id", { it.id }, { b, v -> b.id = v }, { it.ID })
        .addStr("name", { it.name }, { b, v -> b.name = v }, { it.NAME })
        .build()

    /** The titles and their publishers, the key being the title's PUBLISHER_ID. */
    private val publishedQuery: JsonQuery<Published, TTitle> by lazy {
        JsonQueryBuilder<Published, TTitle>()
            .setAlias("t").setBeanFactory(::Published).setTableFactory(TITLE::`as`).setDSLContextSupplier { dsl }
            .addI64("id", { it.id }, { b, v -> b.id = v }, { it.ID })
            .addBeanField(
                "publisher", { it.publisher }, { b, v -> b.publisher = v }, publisherQuery,
                { cq -> cq.where().and(cq.childTable.ID.eq(cq.superTable.PUBLISHER_ID)) },
                { key -> key.addI64("id") { it.PUBLISHER_ID } },
            )
            .build()
    }

    private val byId: JsonContextWhereClause<TTitle> = { t, q, _ -> q.orderBy(t.ID.asc()) }

    private fun fetch(publisher: Publisher): List<Published> =
        publishedQuery.fetchToList(Published(id = 0, publisher = publisher), byId)

    /** The publisher as read: its id, or "none" when there is no bean. */
    private fun read(title: Published): String = title.publisher?.let { it.id.toString() } ?: "none"

    @Test
    fun theKeysShortcut_readsANullKeyAsNoBean() {
        val titles = fetch(Publisher(id = 0))
        // Straße has no publisher
        assertNull(titles[4].publisher)
        assertEquals(1L, titles[0].publisher!!.id)
        assertNull(titles[0].publisher!!.name)
    }

    @Test
    fun theShortcutAndTheSubquery_giveTheSameBeans() {
        val shortcut = fetch(Publisher(id = 0))
        val subquery = fetch(Publisher(id = 0, name = "~"))
        assertEquals(listOf("1", "2", "2", "3", "none", "1"), subquery.map(::read))
        assertEquals(subquery.map(::read), shortcut.map(::read))
        assertEquals("Zélia Books", subquery[0].publisher!!.name)
    }

    @Test
    fun aKeyOfTwoColumns_isNoBeanOnlyWhenBothAreNull() {
        // the publisher named by the title's PUBLISHER_ID and its translated name: a key of two columns
        val titles = JsonQueryBuilder<Published, TTitle>()
            .setAlias("t").setBeanFactory(::Published).setTableFactory(TITLE::`as`).setDSLContextSupplier { dsl }
            .addI64("id", { it.id }, { b, v -> b.id = v }, { it.ID })
            .addBeanField(
                "publisher", { it.publisher }, { b, v -> b.publisher = v }, publisherQuery,
                { cq -> cq.where().and(DSL.falseCondition()) },
                { key -> key.addI64("id") { it.PUBLISHER_ID }.addStr("name") { it.NAME_PT } },
            )
            .build()
        dsl.execute("UPDATE TITLE SET PUBLISHER_ID = NULL, NAME_PT = 'Trovão' WHERE ID = 6")

        val read = titles.fetchToList(Published(id = 0, publisher = Publisher(id = 0, name = "~")), byId)
        // Farmácia São José: a publisher, no translated name
        assertEquals(2L, read[2].publisher!!.id)
        assertNull(read[2].publisher!!.name)
        // Straße: neither
        assertNull(read[4].publisher)
        // Thor: no publisher, a translated name
        assertNull(read[5].publisher!!.id)
        assertEquals("Trovão", read[5].publisher!!.name)
    }

    // :: Every type of key

    class Holder(var id: Long? = null, var twin: Book? = null)

    @Test
    fun aNullKeyOfEveryType_isNoBean() {
        database.dataSource.connection.use { JsonDialect.of(database.dialect).initialize(it) }
        database.ddl.forEach { dsl.execute(it) }
        val published = LocalDateTime.of(2020, 3, 1, 9, 30)
        val catalog = UUID(0x1234L, 1L)
        dsl.insertInto(BOOK)
            .set(BOOK.ID, 1L).set(BOOK.AUTHOR_ID, 7L).set(BOOK.TITLE, "Dawn").set(BOOK.PRICE, BigDecimal("30.50"))
            .set(BOOK.PAGES, 120).set(BOOK.ACTIVE, true).set(BOOK.PUBLISHED, published)
            .set(BOOK.RELEASED, published.toLocalDate()).set(BOOK.CATALOG, catalog)
            .set(BOOK.COVER, byteArrayOf(1, 2, 3)).set(BOOK.KIND, Kind.ESSAY.name)
            .execute()
        // every key column NULL
        dsl.insertInto(BOOK).set(BOOK.ID, 2L).execute()
        val books = Library { dsl }.bookQuery

        fun holders(key: (RelationKey<TBook>) -> Unit, projection: Book): List<Holder> =
            JsonQueryBuilder<Holder, TBook>()
                .setAlias("h").setBeanFactory(::Holder).setTableFactory(BOOK::`as`).setDSLContextSupplier { dsl }
                .addI64("id", { it.id }, { b, v -> b.id = v }, { it.ID })
                .addBeanField("twin", { it.twin }, { b, v -> b.twin = v }, books, { cq -> cq.where() }, key)
                .build()
                .fetchToList(Holder(id = 0, twin = projection)) { t, q, _ -> q.orderBy(t.ID.asc()) }

        val cases: List<Triple<String, (RelationKey<TBook>) -> Unit, Pair<Book, (Book) -> Any?>>> = listOf(
            Triple("I64", { k -> k.addI64("id") { it.AUTHOR_ID } }, Book(id = 0) to { b -> b.id }),
            Triple("I32", { k -> k.addI32("pages") { it.PAGES } }, Book(pages = 0) to { b -> b.pages }),
            Triple("F64", { k -> k.addF64("price") { it.PRICE } }, Book(price = 0.0) to { b -> b.price }),
            Triple("Str", { k -> k.addStr("title") { it.TITLE } }, Book(title = "~") to { b -> b.title }),
            Triple("Enm", { k -> k.addEnm("kind") { it.KIND } }, Book(kind = Kind.NOVEL) to { b -> b.kind }),
            Triple("Bit", { k -> k.addBit("active") { it.ACTIVE } }, Book(active = false) to { b -> b.active }),
            Triple(
                "Ldt", { k -> k.addLdt("published") { it.PUBLISHED } },
                Book(published = Instant.fromEpochSeconds(0)) to { b -> b.published },
            ),
            Triple(
                "Day", { k -> k.addDay("released") { it.RELEASED } },
                Book(released = LocalDate.MIN) to { b -> b.released },
            ),
            Triple(
                "Uid", { k -> k.addUid("catalog") { it.CATALOG } },
                Book(catalog = UUID(0, 0)) to { b -> b.catalog },
            ),
        )
        val expected = mapOf(
            "I64" to 7L, "I32" to 120, "F64" to 30.5, "Str" to "Dawn", "Enm" to Kind.ESSAY, "Bit" to true,
            "Ldt" to Instant.parse("2020-03-01T09:30:00Z"), "Day" to published.toLocalDate(), "Uid" to catalog,
        )
        for ((type, key, shape) in cases) {
            val (projection, valueOf) = shape
            val read = holders(key, projection)
            assertEquals(expected[type], valueOf(assertNotNull(read[0].twin, type)), type)
            assertNull(read[1].twin, type)
        }
        // a binary key: compared by content
        val covers = holders({ k -> k.addBin("cover") { it.COVER } }, Book(cover = ByteArray(0)))
        assertContentEquals(byteArrayOf(1, 2, 3), covers[0].twin!!.cover)
        assertNull(covers[1].twin)
    }
}

class H2RelationKeyTest : RelationKeyTest(TestDatabase.h2())

class PostgresRelationKeyTest : RelationKeyTest(TestDatabase.postgres())
