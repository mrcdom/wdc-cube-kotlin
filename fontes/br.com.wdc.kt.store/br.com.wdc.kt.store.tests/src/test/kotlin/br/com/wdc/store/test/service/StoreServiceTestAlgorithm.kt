package br.com.wdc.store.test.service

import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.purchase.Purchase
import br.com.wdc.store.domain.purchaseitem.PurchaseItem
import br.com.wdc.store.domain.user.User
import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.framework.api.ApiException
import br.com.wdc.store.api.product.ProductListQuery
import br.com.wdc.store.api.product.ProductQuery
import br.com.wdc.store.api.purchase.PurchaseCreate
import br.com.wdc.store.api.purchase.PurchaseCreate.Checkout
import br.com.wdc.store.api.purchase.PurchaseCreate.PurchaseLine
import br.com.wdc.store.api.purchase.PurchaseStructs
import br.com.wdc.store.api.purchase.PurchasesPageQuery
import br.com.wdc.store.api.purchase.ReceiptQuery
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.StoreTestEnvironment
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*

/**
 * Test algorithms shared between [StoreServiceTest] and [StoreServiceRestTest], in process and over HTTP: a read of the
 * repositories the environment gives, and the shopping workflow through the server's actions, for the runners each
 * test gives — the same answers whichever way the actions travel. Each action's rules are tested in process, in
 * [StoreActionsTest].
 */
object StoreServiceTestAlgorithm {

    suspend fun testPurchaseItemFetch(env: StoreTestEnvironment) {
        val pv = ProjectionValues

        val usrPrj = User()
        usrPrj.id = pv.i64
        usrPrj.userName = pv.str

        val prdPrj = Product()
        prdPrj.id = pv.i64
        prdPrj.name = pv.str

        val pchPrj = Purchase()
        pchPrj.id = pv.i64
        pchPrj.user = usrPrj
        pchPrj.buyDate = pv.instant

        val itemPrj = PurchaseItem()
        itemPrj.id = pv.i64
        itemPrj.amount = pv.i32
        itemPrj.product = prdPrj
        itemPrj.price = pv.f64
        itemPrj.purchase = pchPrj

        val purchaseItemList = env.purchaseItemRepo.fetch(
            PurchaseItemCriteria()
                .withUserId(DBReset.ADMIN_ID)
                .withProjection(itemPrj)
        )
        assertEquals(3, purchaseItemList.size, "purchaseItemList.size()")
    }

    /**
     * The workflow of a buyer, through the actions: the catalog, the statement, a checkout and its receipt. [admin] is
     * the runner of the seed's admin; [other], of another user, for whom the admin's purchase does not exist.
     */
    suspend fun testFullShoppingWorkflow(admin: ActionRunner, other: ActionRunner) {
        val products = admin.run(ProductListQuery()).products
        assertEquals(
            listOf(DBReset.COFFEE_MAKER_ID, DBReset.THREAD_SEAL_TAPE_ID, DBReset.FLASH_DRIVE_2GB_ID, DBReset.WILSON_BALL_ID),
            products.map { it.id },
            "by name",
        )
        for (product in products) {
            assertTrue(product.name.isNotBlank(), "Product name can not be empty")
            assertTrue(product.price >= 0.0, "Product price must be greater than or equal to 0.0")

            val sameProduct = admin.run(ProductQuery(product.id)).product
            assertEquals(product.id, sameProduct.id)
            assertEquals(product.name, sameProduct.name)
            assertEquals(product.price, sameProduct.price, 0.001)
            assertFalse(sameProduct.description.isNullOrBlank(), "Product description can not be empty")
        }

        var statement = admin.run(PurchasesPageQuery(page = 0, pageSize = 10)).page
        assertEquals(2, statement.totalItems)
        assertEquals(listOf(DBReset.ADMIN_SECOND_PURCHASE_ID, DBReset.ADMIN_FIRST_PURCHASE_ID), statement.items.map { it.id })
        assertEquals(listOf(2, 1), statement.items.map { it.productNames.size })

        val purchaseId = admin.run(
            PurchaseCreate(Checkout("workflow-1", listOf(PurchaseLine(DBReset.FLASH_DRIVE_2GB_ID, 1), PurchaseLine(DBReset.THREAD_SEAL_TAPE_ID, 2)))),
        ).purchaseId
        assertEquals(DBReset.ADMIN_SECOND_PURCHASE_ID + 1, purchaseId)

        statement = admin.run(PurchasesPageQuery(page = 0, pageSize = 10)).page
        assertEquals(3, statement.totalItems)
        val lastPurchase = statement.items[0]
        assertEquals(purchaseId, lastPurchase.id)
        assertEquals(2, lastPurchase.productNames.size)
        assertEquals(21.34, lastPurchase.total, 1e-9)

        val receipt = admin.run(ReceiptQuery(purchaseId)).receipt
        assertEquals(21.34, receipt.total, 1e-9)
        assertEquals(
            listOf(Triple("USB Flash Drive 2GB", 16.0, 1), Triple("Thread Seal Tape", 2.67, 2)),
            receipt.lines.map { Triple(it.productName, it.price, it.quantity) },
            "each line at its product's price when it was bought",
        )

        // the receipt belongs to the buyer: for another user, the purchase does not exist
        val refused = assertThrows(ApiException::class.java) { runBlocking { other.run(ReceiptQuery(purchaseId)) } }
        assertSame(PurchaseStructs.Error.NOT_FOUND, refused.error)
        assertTrue(other.run(PurchasesPageQuery(0, 10)).page.items.none { it.id == purchaseId })
    }
}
