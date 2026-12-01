package br.com.wdc.store.test.repository

import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.purchase.Purchase
import br.com.wdc.store.domain.purchaseitem.PurchaseItem
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * After an insert over HTTP, the caller's bean is the row as the server stored it, not as it was sent: what the server
 * decides on its own — a price, a date, the markup it accepts — comes back in the answer and is copied into the bean,
 * the same as a repository in process would have left it.
 */
class RestInsertCompletesTheBeanTest {

    companion object {
        private val env = RestTestEnvironment("wedocode-store-rest-insert-completes")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    @Test
    fun anItem_comesBackWithThePriceTheServerGaveIt_andKeepsTheCallersPurchase() {
        runBlocking {
            val productPrice = env.productRepo.fetchById(DBReset.FLASH_DRIVE_2GB_ID)!!.price!!
            // a purchase as one read from the server: it carries more than its key
            val purchase = Purchase().apply {
                id = DBReset.ADMIN_FIRST_PURCHASE_ID
                buyDate = Clock.System.now()
                user = User().apply { id = DBReset.ADMIN_ID }
            }
            val item = PurchaseItem().apply {
                amount = 3
                this.purchase = purchase
                product = Product().apply { id = DBReset.FLASH_DRIVE_2GB_ID }
            }

            assertTrue(env.purchaseItemRepo.insert(item), "the purchase is written by its key, whatever else it carries")

            assertNotNull(item.id)
            assertEquals(productPrice, item.price, "the price the server read from the product")
            assertEquals(3, item.amount)
            assertSame(purchase, item.purchase, "the caller's bean keeps the purchase it was given")
            assertNotNull(purchase.buyDate, "untouched")
            assertEquals(DBReset.FLASH_DRIVE_2GB_ID, item.product!!.id)

            val stored = env.purchaseItemRepo.fetchById(item.id!!)!!
            assertEquals(productPrice, stored.price)
            assertEquals(3, stored.amount)
        }
    }

    @Test
    fun aPurchaseSentWithoutADate_comesBackDatedByTheServer() {
        runBlocking {
            val buyer = User().apply { id = DBReset.FULANO_ID }
            val purchase = Purchase().apply { user = buyer }
            val before = Clock.System.now()

            assertTrue(env.purchaseRepo.insert(purchase))

            assertNotNull(purchase.id)
            val dated = purchase.buyDate
            assertNotNull(dated, "the date the server gave the purchase")
            assertTrue(dated!! > before - 1.minutes && dated < before + 1.minutes, "now, by the server's clock: $dated")
            assertSame(buyer, purchase.user, "the buyer the caller named stays as given")
        }
    }

    @Test
    fun aProduct_comesBackWithTheDescriptionAsItWasStored() {
        runBlocking {
            val product = Product().apply {
                name = "Completed by the server"
                price = 12.5
                description = "<p>Kept</p><script>alert(1)</script>"
            }

            assertTrue(env.productRepo.insert(product))

            assertEquals("<p>Kept</p>", product.description, "what the server dropped is not in the caller's bean either")
            assertEquals(product.description, env.productRepo.fetchById(product.id!!)!!.description)
            assertEquals("Completed by the server", product.name)
            assertEquals(12.5, product.price)
        }
    }
}
