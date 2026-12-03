package br.com.wdc.store.test.repository

import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.store.domain.purchase.Purchase
import br.com.wdc.store.domain.purchaseitem.PurchaseItem
import br.com.wdc.store.domain.purchaseitem.PurchaseItemRepository
import br.com.wdc.store.scripts.sgbd.DBReset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking
import br.com.wdc.store.domain.purchase.PurchaseRepository
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import org.junit.jupiter.api.extension.RegisterExtension

class PurchaseRepositoryTest : AbstractPurchaseRepositoryTest() {

    companion object {
        private val env = TestEnvironment()

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    override fun repo(): PurchaseRepository = env.purchaseRepo

    override fun purchaseItemRepo(): PurchaseItemRepository = env.purchaseItemRepo

    /**
     * In process only: through REST the codec carries an item inside a purchase without the item's purchase, so the
     * shape does not reach the server.
     */
    @Test
    fun theItemsOfAPurchase_doNotBringItsItemsAgain_theRepositoryOfPurchasesRefusesIt() {
        runBlocking {
            val pv = ProjectionValues
            fun purchaseWith(item: PurchaseItem) = Purchase().apply { id = pv.i64; this.items = pv.singletonList(item, null, limit = PurchaseRepository.MAX_ITEMS) }
            val itemWithItsPurchasesItems = PurchaseItem().apply { id = pv.i64; purchase = purchaseWith(PurchaseItem().apply { id = pv.i64 }) }
            assertFailsWith<InvalidRequestException> {
                repo().fetchById(DBReset.ADMIN_SECOND_PURCHASE_ID, purchaseWith(itemWithItsPurchasesItems))
            }
            // the purchase of each item, without its items, is read
            val itemWithItsPurchase = PurchaseItem().apply { id = pv.i64; purchase = Purchase().apply { id = pv.i64; buyDate = pv.instant } }
            val purchase = repo().fetchById(DBReset.ADMIN_SECOND_PURCHASE_ID, purchaseWith(itemWithItsPurchase))!!
            assertEquals(2, purchase.items!!.size)
        }
    }
}
