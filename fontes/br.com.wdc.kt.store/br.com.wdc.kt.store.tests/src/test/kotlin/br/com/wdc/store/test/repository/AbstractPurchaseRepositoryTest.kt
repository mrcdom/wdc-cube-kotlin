package br.com.wdc.store.test.repository

import br.com.wdc.store.domain.purchase.PurchaseCriteria
import kotlinx.coroutines.runBlocking
import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.purchase.Purchase
import br.com.wdc.store.domain.purchaseitem.PurchaseItem
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.domain.purchaseitem.PurchaseItemRepository
import br.com.wdc.store.domain.purchase.PurchaseRepository
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.projection.PV
import br.com.wdc.framework.domain.repository.RowCap
import kotlin.test.assertFailsWith
import br.com.wdc.store.scripts.sgbd.DBReset
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import br.com.wdc.framework.domain.exception.BusinessException
import kotlin.time.Clock
import kotlin.time.Instant

abstract class AbstractPurchaseRepositoryTest {

    protected abstract fun repo(): PurchaseRepository

    protected abstract fun purchaseItemRepo(): PurchaseItemRepository

    private fun purchaseProjectionWithUser(): Purchase {
        val prj = Purchase()
        prj.id = PV.i64
        prj.buyDate = PV.instant
        prj.user = User()
        prj.user!!.id = PV.i64
        return prj
    }

    // :: fetch

    @Test
    fun fetchAll_returnsSeededPurchases() = runBlocking {
        val purchases = repo().fetch(PurchaseCriteria())
        assertEquals(2, purchases.size)
    }

    @Test
    fun fetchById_returnsCorrectPurchase() = runBlocking {
        val purchase = repo().fetchById(DBReset.ADMIN_FIRST_PURCHASE_ID, purchaseProjectionWithUser())
        assertNotNull(purchase)
        assertNotNull(purchase!!.buyDate)
        assertNotNull(purchase.user)
        assertEquals(DBReset.ADMIN_ID, purchase.user!!.id)
    }

    @Test
    fun fetchById_nonExistent_returnsNull() = runBlocking {
        val purchase = repo().fetchById(Long.MAX_VALUE, null)
        assertNull(purchase)
    }

    @Test
    fun fetchWithProjection_onlyRequestedFields() = runBlocking {
        val projection = Purchase()
        projection.id = PV.i64
        projection.buyDate = PV.instant

        val purchase = repo().fetchById(DBReset.ADMIN_FIRST_PURCHASE_ID, projection)
        assertNotNull(purchase)
        assertEquals(DBReset.ADMIN_FIRST_PURCHASE_ID, purchase!!.id)
        assertNotNull(purchase.buyDate)
    }

    @Test
    fun fetchByUserId() = runBlocking {
        val criteria = PurchaseCriteria()
            .withUserId(DBReset.ADMIN_ID)
            .withProjection(purchaseProjectionWithUser())
        val purchases = repo().fetch(criteria)
        assertEquals(2, purchases.size)
        for (p in purchases) {
            assertEquals(DBReset.ADMIN_ID, p.user!!.id)
        }
    }

    @Test
    fun fetchByUserId_noResults() = runBlocking {
        val purchases = repo().fetch(PurchaseCriteria().withUserId(DBReset.JOHN_DOE_ID))
        assertTrue(purchases.isEmpty())
    }

    @Test
    fun fetchByPurchaseId() = runBlocking {
        val purchases = repo().fetch(PurchaseCriteria().withPurchaseId(DBReset.ADMIN_SECOND_PURCHASE_ID))
        assertEquals(1, purchases.size)
        assertEquals(DBReset.ADMIN_SECOND_PURCHASE_ID, purchases[0].id)
    }

    @Test
    fun fetchWithOffsetAndLimit() = runBlocking {
        val purchases = repo().fetch(
            PurchaseCriteria()
                .withOrderBy(PurchaseCriteria.OrderBy.OLDEST_FIRST),
            offset = 1, limit = 1,
        )
        assertEquals(listOf<Long?>(DBReset.ADMIN_SECOND_PURCHASE_ID), purchases.map { it.id })
    }

    @Test
    fun fetchWithOrderAscending() = runBlocking {
        val purchases = repo().fetch(
            PurchaseCriteria()
                .withOrderBy(PurchaseCriteria.OrderBy.OLDEST_FIRST)
        )
        assertEquals(2, purchases.size)
        assertTrue(purchases[0].id!! <= purchases[1].id!!)
    }

    @Test
    fun fetchWithOrderDescending() = runBlocking {
        val purchases = repo().fetch(
            PurchaseCriteria()
                .withOrderBy(PurchaseCriteria.OrderBy.NEWEST_FIRST)
        )
        assertEquals(2, purchases.size)
        assertTrue(purchases[0].id!! >= purchases[1].id!!)
    }

    // :: count

    @Test
    fun countAll_returnsTwo() = runBlocking {
        val count = repo().count(PurchaseCriteria())
        assertEquals(2, count)
    }

    @Test
    fun countByUserId() = runBlocking {
        val count = repo().count(PurchaseCriteria().withUserId(DBReset.ADMIN_ID))
        assertEquals(2, count)
    }

    @Test
    fun countNonExistent_returnsZero() = runBlocking {
        val count = repo().count(PurchaseCriteria().withPurchaseId(Long.MAX_VALUE))
        assertEquals(0, count)
    }

    // :: insert

    @Test
    fun insert_newPurchase() = runBlocking {
        val purchase = Purchase()
        purchase.buyDate = Clock.System.now()
        purchase.user = User()
        purchase.user!!.id = DBReset.JOHN_DOE_ID

        val inserted = repo().insert(purchase)
        assertTrue(inserted)
        assertNotNull(purchase.id)

        val fetched = repo().fetchById(purchase.id!!, purchaseProjectionWithUser())
        assertNotNull(fetched)
        assertEquals(DBReset.JOHN_DOE_ID, fetched!!.user!!.id)
    }

    @Test
    fun insert_withoutADate_givesBackTheInstantTheColumnKeeps() = runBlocking {
        val purchase = Purchase()
        purchase.user = User()
        purchase.user!!.id = DBReset.JOHN_DOE_ID

        assertTrue(repo().insert(purchase))
        val fetched = repo().fetchById(purchase.id!!, purchaseProjectionWithUser())
        assertEquals(fetched!!.buyDate, purchase.buyDate, "to the microsecond, as the row is read back")
        assertEquals(0, purchase.buyDate!!.nanosecondsOfSecond % 1000)
    }

    @Test
    fun insert_ofAnInstantFinerThanTheColumn_givesItBackCutToTheMicrosecond() = runBlocking {
        val purchase = Purchase()
        purchase.user = User()
        purchase.user!!.id = DBReset.JOHN_DOE_ID
        purchase.buyDate = Instant.parse("2026-12-24T10:15:30.123456789Z")

        assertTrue(repo().insert(purchase))
        assertEquals(Instant.parse("2026-12-24T10:15:30.123456Z"), purchase.buyDate)
        assertEquals(purchase.buyDate, repo().fetchById(purchase.id!!, purchaseProjectionWithUser())!!.buyDate)
    }

    @Test
    fun insertForCheckout_withoutADate_givesBackTheInstantTheColumnKeeps() = runBlocking {
        val purchase = Purchase()
        purchase.user = User()
        purchase.user!!.id = DBReset.JOHN_DOE_ID

        repo().insertForCheckout(purchase, "checkout-date")
        val fetched = repo().fetchById(purchase.id!!, purchaseProjectionWithUser())
        assertEquals(fetched!!.buyDate, purchase.buyDate, "to the microsecond, as the row is read back")
        assertEquals(0, purchase.buyDate!!.nanosecondsOfSecond % 1000)
    }

    @Test
    fun insertForCheckout_ofAnInstantFinerThanTheColumn_givesItBackCutToTheMicrosecond() = runBlocking {
        val purchase = Purchase()
        purchase.user = User()
        purchase.user!!.id = DBReset.JOHN_DOE_ID
        purchase.buyDate = Instant.parse("2026-12-24T10:15:30.123456789Z")

        repo().insertForCheckout(purchase, "checkout-fine-date")
        assertEquals(Instant.parse("2026-12-24T10:15:30.123456Z"), purchase.buyDate)
        assertEquals(purchase.buyDate, repo().fetchById(purchase.id!!, purchaseProjectionWithUser())!!.buyDate)
    }

    // :: update

    @Test
    fun update_existingPurchase() = runBlocking {
        val prj = purchaseProjectionWithUser()
        val original = repo().fetchById(DBReset.ADMIN_FIRST_PURCHASE_ID, prj)
        assertNotNull(original)

        val updated = Purchase()
        updated.id = original!!.id
        updated.buyDate = Clock.System.now()
        updated.user = User()
        updated.user!!.id = DBReset.JANE_ROE_ID

        val result = repo().update(updated, original)
        assertTrue(result)

        val fetched = repo().fetchById(DBReset.ADMIN_FIRST_PURCHASE_ID, prj)
        assertEquals(DBReset.JANE_ROE_ID, fetched!!.user!!.id)
    }

    // :: insertOrUpdate

    @Test
    fun insertOrUpdate_insertsWhenNew() = runBlocking {
        val purchase = Purchase()
        purchase.buyDate = Clock.System.now()
        purchase.user = User()
        purchase.user!!.id = DBReset.JANE_ROE_ID

        val result = repo().insertOrUpdate(purchase, null)
        assertTrue(result)
        assertNotNull(purchase.id)

        val fetched = repo().fetchById(purchase.id!!, purchaseProjectionWithUser())
        assertNotNull(fetched)
        assertEquals(DBReset.JANE_ROE_ID, fetched!!.user!!.id)
    }

    @Test
    fun insertOrUpdate_updatesWhenExisting() = runBlocking {
        val purchase = Purchase()
        purchase.id = DBReset.ADMIN_FIRST_PURCHASE_ID
        purchase.buyDate = Clock.System.now()
        purchase.user = User()
        purchase.user!!.id = DBReset.JOHN_DOE_ID

        val old = repo().fetchById(DBReset.ADMIN_FIRST_PURCHASE_ID, purchaseProjectionWithUser())
        val result = repo().insertOrUpdate(purchase, old)
        assertTrue(result)

        val fetched = repo().fetchById(DBReset.ADMIN_FIRST_PURCHASE_ID, purchaseProjectionWithUser())
        assertEquals(DBReset.JOHN_DOE_ID, fetched!!.user!!.id)
    }

    // :: delete

    @Test
    fun deleteByPurchaseId_removesItsItemsFirst() = runBlocking {
        val deleted = repo().delete(PurchaseCriteria().withPurchaseId(DBReset.ADMIN_FIRST_PURCHASE_ID))
        assertEquals(1, deleted)
        assertEquals(1, repo().count(PurchaseCriteria()))
        assertEquals(2, purchaseItemRepo().count(PurchaseItemCriteria()))
    }

    @Test
    fun deleteByUserId() = runBlocking {
        val deleted = repo().delete(PurchaseCriteria().withUserId(DBReset.ADMIN_ID))
        assertEquals(2, deleted)
        assertEquals(0, repo().count(PurchaseCriteria()))
        assertEquals(0, purchaseItemRepo().count(PurchaseItemCriteria()))
    }

    @Test
    fun deleteByProductId_resolvesThePurchasesBeforeRemovingTheItems() = runBlocking {
        val deleted = repo().delete(PurchaseCriteria().withProductId(DBReset.THREAD_SEAL_TAPE_ID))
        assertEquals(1, deleted)
        assertEquals(listOf<Long?>(DBReset.ADMIN_FIRST_PURCHASE_ID), repo().fetch(PurchaseCriteria()).map { it.id })
        assertEquals(1, purchaseItemRepo().count(PurchaseItemCriteria()))
    }

    /** More purchases than one statement names (1000 a part): they all go, in parts. */
    @Test
    fun deleteOfManyPurchases_takesThemAll() = runBlocking {
        val many = 1_005
        repeat(many) {
            val purchase = Purchase()
            purchase.buyDate = Clock.System.now()
            purchase.user = User().also { it.id = DBReset.JOHN_DOE_ID }
            assertTrue(repo().insert(purchase))
        }
        assertEquals(many, repo().delete(PurchaseCriteria().withUserId(DBReset.JOHN_DOE_ID)))
        assertEquals(0, repo().count(PurchaseCriteria().withUserId(DBReset.JOHN_DOE_ID)))
        assertEquals(2, repo().count(PurchaseCriteria()))
    }

    @Test
    fun deleteNonExistent_returnsZero() = runBlocking {
        val deleted = repo().delete(PurchaseCriteria().withPurchaseId(Long.MAX_VALUE))
        assertEquals(0, deleted)
    }

    @Test
    fun delete_withEmptyCriteria_isRefused_andDeletesNothing() = runBlocking {
        assertThrows(BusinessException::class.java) {
            runBlocking { repo().delete(PurchaseCriteria()) }
        }
        assertEquals(2, repo().count(PurchaseCriteria()))
        assertEquals(3, purchaseItemRepo().count(PurchaseItemCriteria()))
    }

    @Test
    fun update_withoutId_isRefused() = runBlocking<Unit> {
        assertThrows(BusinessException::class.java) {
            runBlocking { repo().update(Purchase().apply { buyDate = Clock.System.now() }) }
        }
    }

    // :: The purchase date

    @Test
    fun buyDate_isTheSameInstantOnTheWayInAndOut() = runBlocking {
        // the seed writes 2010-01-01 14:30 and 2011-04-03 09:15, in UTC
        val seeded = repo().fetchById(DBReset.ADMIN_FIRST_PURCHASE_ID)!!
        assertEquals(Instant.parse("2010-01-01T14:30:00Z"), seeded.buyDate)

        val moment = Instant.parse("2024-07-15T21:45:10Z")
        val purchase = Purchase().apply { buyDate = moment; user = User().apply { id = DBReset.JOHN_DOE_ID } }
        assertTrue(repo().insert(purchase))
        assertEquals(moment, repo().fetchById(purchase.id!!)!!.buyDate)
    }

    @Test
    fun criteria_buyDate() = runBlocking {
        val first = DBReset.ADMIN_FIRST_PURCHASE_ID
        val second = DBReset.ADMIN_SECOND_PURCHASE_ID
        fun byId() = PurchaseCriteria().withOrderBy(PurchaseCriteria.OrderBy.OLDEST_FIRST)

        assertEquals(listOf<Long?>(first), ids(byId().withBuyDate(Instant.parse("2010-01-01T14:30:00Z"))))
        assertEquals(listOf<Long?>(second), ids(byId().withBuyDate { it.gt(Instant.parse("2010-01-01T14:30:00Z")) }))
        assertEquals(
            listOf<Long?>(first, second),
            ids(byId().withBuyDate { it.ge(Instant.parse("2010-01-01T14:30:00Z")) }),
        )
        assertEquals(
            listOf<Long?>(second),
            ids(
                byId().withBuyDate {
                    it.between(Instant.parse("2011-01-01T00:00:00Z"), Instant.parse("2011-12-31T23:59:59Z"))
                },
            ),
        )
    }

    // :: Expressive criteria and ordering

    @Test
    fun criteria_productId_reachesThePurchaseThroughItsItems() = runBlocking {
        val first = DBReset.ADMIN_FIRST_PURCHASE_ID
        val second = DBReset.ADMIN_SECOND_PURCHASE_ID
        fun byId() = PurchaseCriteria().withOrderBy(PurchaseCriteria.OrderBy.OLDEST_FIRST)

        assertEquals(listOf<Long?>(first), ids(byId().withProductId(DBReset.COFFEE_MAKER_ID)))
        assertEquals(listOf<Long?>(second), ids(byId().withProductId(DBReset.WILSON_BALL_ID)))
        assertEquals(emptyList<Long?>(), ids(byId().withProductId(DBReset.FLASH_DRIVE_2GB_ID)))
        assertEquals(
            listOf<Long?>(first, second),
            ids(byId().withProductId { it.isIn(listOf(DBReset.COFFEE_MAKER_ID, DBReset.THREAD_SEAL_TAPE_ID)) }),
        )
        assertEquals(1, repo().count(PurchaseCriteria().withProductId(DBReset.COFFEE_MAKER_ID)))
        // the fields accumulate with AND
        assertEquals(emptyList<Long?>(), ids(byId().withProductId(DBReset.COFFEE_MAKER_ID).withPurchaseId(second)))
    }

    @Test
    fun criteria_or_withinAField() = runBlocking {
        val both = PurchaseCriteria()
            .withOrderBy(PurchaseCriteria.OrderBy.OLDEST_FIRST)
            .withPurchaseId { it.or().eq(DBReset.ADMIN_FIRST_PURCHASE_ID) }
            .withPurchaseId { it.eq(DBReset.ADMIN_SECOND_PURCHASE_ID) }
        assertEquals(listOf<Long?>(DBReset.ADMIN_FIRST_PURCHASE_ID, DBReset.ADMIN_SECOND_PURCHASE_ID), ids(both))
    }

    @Test
    fun orderBy_purchaseDate() = runBlocking {
        val first = DBReset.ADMIN_FIRST_PURCHASE_ID
        val second = DBReset.ADMIN_SECOND_PURCHASE_ID
        assertEquals(listOf<Long?>(second, first), ids(PurchaseCriteria().withOrderBy(PurchaseCriteria.OrderBy.MOST_RECENT_PURCHASE_FIRST)))
        assertEquals(listOf<Long?>(first, second), ids(PurchaseCriteria().withOrderBy(PurchaseCriteria.OrderBy.EARLIEST_PURCHASE_FIRST)))
    }

    @Test
    fun fetchPage_reportsTheTotalAndThePages() = runBlocking {
        val criteria = PurchaseCriteria().withOrderBy(PurchaseCriteria.OrderBy.OLDEST_FIRST)
        val page = repo().fetchPage(criteria, 1, 1)
        assertEquals(listOf<Long?>(DBReset.ADMIN_SECOND_PURCHASE_ID), page.items.map { it.id })
        assertEquals(2, page.totalItems)
        assertEquals(2, page.totalPages)
        assertEquals(1, page.page)
    }

    @Test
    fun fetchPage_pastTheLastPage_isTheLast() = runBlocking {
        // two purchases, one a page: the page after the second is the second
        val criteria = PurchaseCriteria().withOrderBy(PurchaseCriteria.OrderBy.OLDEST_FIRST)
        val page = repo().fetchPage(criteria, 5, 1)
        assertEquals(1, page.page)
        assertEquals(listOf<Long?>(DBReset.ADMIN_SECOND_PURCHASE_ID), page.items.map { it.id })
        assertEquals(2, page.totalItems)
        assertEquals(2, page.totalPages)

        val counted = repo().fetchAndCount(criteria, offset = 5, limit = 1)
        assertTrue(counted.items.isEmpty())
        assertEquals(2, counted.totalItems)
    }

    @Test
    fun fetchPage_ofAnEmptyList_isTheFirst() = runBlocking {
        val page = repo().fetchPage(PurchaseCriteria().withUserId(-1L), 3, 10)
        assertEquals(0, page.page)
        assertTrue(page.items.isEmpty())
        assertEquals(0, page.totalItems)
    }

    // :: Purchase items

    @Test
    fun insert_cascadesTheItems() = runBlocking {
        val purchase = Purchase().apply {
            buyDate = Clock.System.now()
            user = User().apply { id = DBReset.JOHN_DOE_ID }
            items = mutableListOf(
                PurchaseItem().apply { product = Product().apply { id = DBReset.COFFEE_MAKER_ID }; amount = 2; price = 199.99 },
                PurchaseItem().apply { product = Product().apply { id = DBReset.FLASH_DRIVE_2GB_ID }; amount = 1; price = 16.0 },
            )
        }
        assertTrue(repo().insert(purchase))

        val stored = purchaseItemRepo().fetch(
            PurchaseItemCriteria().withPurchaseId(purchase.id).withOrderBy(PurchaseItemCriteria.OrderBy.MOST_EXPENSIVE_FIRST)
        )
        assertEquals(listOf<Long?>(DBReset.COFFEE_MAKER_ID, DBReset.FLASH_DRIVE_2GB_ID), stored.map { it.productId })
        assertEquals(listOf<Int?>(2, 1), stored.map { it.amount })
        // the products' current prices: through the API, the server sets them (RestPurchaseItemPriceTest)
        assertEquals(listOf<Double?>(199.99, 16.0), stored.map { it.price })
        assertTrue(stored.all { it.purchaseId == purchase.id })
        // the bean comes out complete: each item with the key it received
        assertEquals(stored.map { it.id }.toSet(), purchase.items!!.map { it.id }.toSet())
    }

    @Test
    fun fetchWithItems_andTheirProducts() = runBlocking {
        val projection = Purchase().apply {
            id = PV.i64
            user = User().apply { id = PV.i64; name = PV.str }
            items = PV.singletonList(
                PurchaseItem().apply { id = PV.i64; price = PV.f64; product = Product().apply { id = PV.i64; name = PV.str } },
                PurchaseItemCriteria(),
                limit = PurchaseRepository.MAX_ITEMS,
            )
        }
        val purchase = repo().fetchById(DBReset.ADMIN_SECOND_PURCHASE_ID, projection)!!
        assertEquals("John Smith", purchase.user!!.name)
        assertNull(purchase.buyDate)
        assertEquals(setOf<String?>("Wilson Ball", "Thread Seal Tape"), purchase.items!!.map { it.product!!.name }.toSet())
        assertTrue(purchase.items!!.all { it.amount == null })
    }

    @Test
    fun fetchWithProjectionList_filterItemsByCriteria() = runBlocking {

        val itemPrj = PurchaseItem()
        itemPrj.id = PV.i64
        itemPrj.amount = PV.i32
        itemPrj.product = Product()
        itemPrj.product!!.id = PV.i64

        val itemCriteria = PurchaseItemCriteria()
            .withProductId(DBReset.WILSON_BALL_ID)

        val projection = Purchase()
        projection.id = PV.i64
        projection.items = PV.singletonList(itemPrj, itemCriteria, limit = PurchaseRepository.MAX_ITEMS)

        val purchase = repo().fetchById(DBReset.ADMIN_SECOND_PURCHASE_ID, projection)
        assertNotNull(purchase)
        assertNotNull(purchase!!.items)
        assertEquals(1, purchase.items!!.size)
        assertEquals(DBReset.WILSON_BALL_ID, purchase.items!![0].product!!.id)
    }

    @Test
    fun fetchWithProjectionList_ordersAndSlicesTheItems() = runBlocking {
        fun itemPrj() = PurchaseItem().apply { id = PV.i64; price = PV.f64 }
        fun itemsOf(items: MutableList<PurchaseItem>): List<Double?> {
            val projection = Purchase().apply { id = PV.i64; this.items = items }
            return runBlocking { repo().fetchById(DBReset.ADMIN_SECOND_PURCHASE_ID, projection) }!!.items!!.map { it.price }
        }

        val expensiveFirst = PurchaseItemCriteria().withOrderBy(PurchaseItemCriteria.OrderBy.MOST_EXPENSIVE_FIRST)
        assertEquals(listOf<Double?>(45.3, 2.67), itemsOf(PV.singletonList(itemPrj(), expensiveFirst, limit = PurchaseRepository.MAX_ITEMS)))

        val newestFirst = PurchaseItemCriteria().withOrderBy(PurchaseItemCriteria.OrderBy.NEWEST_FIRST)
        assertEquals(listOf<Double?>(2.67, 45.3), itemsOf(PV.singletonList(itemPrj(), newestFirst, limit = PurchaseRepository.MAX_ITEMS)))

        assertEquals(listOf<Double?>(45.3), itemsOf(PV.singletonList(itemPrj(), expensiveFirst, limit = 1)))
        assertEquals(listOf<Double?>(2.67), itemsOf(PV.singletonList(itemPrj(), expensiveFirst, limit = 1, offset = 1)))
    }

    // :: The items of a purchase are asked as a slice

    @Test
    fun theItemsOfAPurchase_areAskedWithALimit_andReadPageByPage() {
        runBlocking {
            val count = RowCap.MAX_ROWS + 1
            val purchase = Purchase().apply {
                user = User().apply { id = DBReset.JOHN_DOE_ID }
                items = MutableList(count) { PurchaseItem().apply { product = Product().apply { id = DBReset.THREAD_SEAL_TAPE_ID }; amount = 1 } }
            }
            assertTrue(repo().insert(purchase))
            assertEquals(count, purchaseItemRepo().count(PurchaseItemCriteria().withPurchaseId(purchase.id)))
            fun itemPrj() = PurchaseItem().apply { id = PV.i64 }

            // without a limit: refused by the repository, whatever the number of items — nothing bounds it
            assertFailsWith<InvalidRequestException> {
                repo().fetchById(purchase.id!!, Purchase().apply { id = PV.i64; items = mutableListOf(itemPrj()) })
            }
            assertFailsWith<InvalidRequestException> {
                repo().fetchById(DBReset.ADMIN_SECOND_PURCHASE_ID, Purchase().apply { id = PV.i64; items = PV.singletonList(itemPrj(), null) })
            }
            assertFailsWith<InvalidRequestException> {
                repo().fetch(PurchaseCriteria().withProjection(Purchase().apply { id = PV.i64; items = mutableListOf(itemPrj()) }))
            }

            // sliced, the items are read page by page
            val oldestFirst = PurchaseItemCriteria().withOrderBy(PurchaseItemCriteria.OrderBy.OLDEST_FIRST)
            val first = repo().fetchById(
                id = purchase.id!!,
                projection = Purchase().apply { id = PV.i64; items = PV.singletonList(itemPrj(), oldestFirst, limit = RowCap.MAX_ROWS) },
            )!!
            assertEquals(RowCap.MAX_ROWS, first.items!!.size)
            val rest = repo().fetchById(
                id = purchase.id!!,
                projection = Purchase().apply {
                    id = PV.i64
                    items = PV.singletonList(itemPrj(), oldestFirst, limit = RowCap.MAX_ROWS, offset = RowCap.MAX_ROWS)
                },
            )!!
            assertEquals(1, rest.items!!.size)
            assertFalse(rest.items!![0].id in first.items!!.map { it.id })

            // a small purchase is read whole by a slice that holds it
            val seeded = repo().fetchById(
                id = DBReset.ADMIN_SECOND_PURCHASE_ID,
                projection = Purchase().apply { id = PV.i64; items = PV.singletonList(itemPrj(), null, limit = PurchaseRepository.MAX_ITEMS) },
            )!!
            assertEquals(2, seeded.items!!.size)
        }
    }

    @Test
    fun anItemsPurchase_doesNotBringItsItems_theRepositoryOfItemsRefusesIt() {
        runBlocking {
            // every item would bring all the items of its purchase: the repository of items knows the way back
            val itemWithItsPurchasesItems = PurchaseItem().apply {
                id = PV.i64
                purchase = Purchase().apply { id = PV.i64; buyDate = PV.instant; items = mutableListOf(PurchaseItem().apply { id = PV.i64 }) }
            }
            assertFailsWith<InvalidRequestException> {
                purchaseItemRepo().fetch(PurchaseItemCriteria().withPurchaseId(DBReset.ADMIN_SECOND_PURCHASE_ID).withProjection(itemWithItsPurchasesItems))
            }
            assertFailsWith<InvalidRequestException> {
                purchaseItemRepo().fetchById(DBReset.ADMIN_SECOND_PURCHASE_ITEM0_ID, itemWithItsPurchasesItems)
            }

            // the item's purchase, without its items, is read
            val items = purchaseItemRepo().fetch(
                PurchaseItemCriteria().withPurchaseId(DBReset.ADMIN_SECOND_PURCHASE_ID).withProjection(
                    PurchaseItem().apply { id = PV.i64; this.purchase = Purchase().apply { id = PV.i64; buyDate = PV.instant } },
                ),
            )
            assertEquals(2, items.size)
            assertTrue(items.all { it.purchase!!.buyDate != null })
        }
    }

    @Test
    fun insert_leavesTheDateAsTheRowKeepsIt() {
        runBlocking {
            // more precise than the column: the bean says what a read of the row says, not what was sent
            val purchase = Purchase().apply {
                buyDate = Instant.parse("2024-07-15T21:45:10.123456789Z")
                user = User().apply { id = DBReset.JOHN_DOE_ID }
            }
            assertTrue(repo().insert(purchase))
            assertEquals(repo().fetchById(purchase.id!!)!!.buyDate, purchase.buyDate)
        }
    }

    private suspend fun ids(criteria: PurchaseCriteria): List<Long?> = repo().fetch(criteria).map { it.id }

    @Test
    fun deleteWithOnlyAGroupThatFiltersNothing_isRefused() = runBlocking {
        // an alternative group is no criterion of the purchase: alone, and empty, it would be "no filter at all"
        assertThrows(BusinessException::class.java) {
            runBlocking { repo().delete(PurchaseCriteria().withAnyOf(listOf(PurchaseCriteria()))) }
        }
        assertEquals(2, repo().count(PurchaseCriteria()))
        assertEquals(3, purchaseItemRepo().count(PurchaseItemCriteria()))
    }
}
