package br.com.wdc.store.test.transaction

import br.com.wdc.framework.domain.exception.UnauthenticatedException
import br.com.wdc.framework.domain.exception.AccessDeniedException
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.purchase.Purchase
import br.com.wdc.store.domain.purchase.PurchaseCriteria
import br.com.wdc.store.domain.purchaseitem.PurchaseItem
import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.persistence.client.RestTransactionService
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import br.com.wdc.store.persistence.client.inRemoteTransaction
import kotlin.test.assertFailsWith

/** The remote transaction with security on: it requires authentication, and the owner is the user. */
class SecuredRemoteTransactionRestTest {

    companion object {
        private val env = RestTestEnvironment("wedocode-store-rest-secured-remote-tx", jwtSecret = "test-secret-with-enough-length-0123456789")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    @AfterEach
    fun signOut() = env.logout()

    private fun item(productId: Long, purchase: Purchase) = PurchaseItem().apply {
        this.purchase = purchase
        product = Product().apply { id = productId }
        amount = 1
        // no price: a customer does not send it — the repository reads the product's before the INSERT
    }

    /** A line of a new purchase, sent with it: no purchase of its own, no price. */
    private fun line(productId: Long) = PurchaseItem().apply {
        product = Product().apply { id = productId }
        amount = 1
    }

    /** A purchase of fulano's, made by himself: a customer buys only for themselves, and the server dates it. */
    private fun fulanosPurchase() = Purchase().apply {
        user = User().apply { id = DBReset.FULANO_ID }
    }

    @Test
    fun withoutAuthentication_theTransactionEndpointsAreRefused() {
        val e = assertThrows(UnauthenticatedException::class.java) { env.postJson("/api/tx/begin", "{}") }
        assertTrue(e.message!!.startsWith("HTTP 401"), e.message)
    }

    @Test
    fun customer_buysInOneTransaction_underTheirOwnScope() = runBlocking {
        env.loginAs("fulano")
        // a customer adds lines only with the purchase they belong to: the checkout sends them together
        val purchase = fulanosPurchase().apply {
            items = mutableListOf(line(DBReset.COFFEE_MAKER_ID), line(DBReset.FLASH_DRIVE_2GB_ID))
        }
        RestTransactionService(env.transport).required {
            assertTrue(env.purchaseRepo.insert(purchase))
            // the reads inside the transaction see what it wrote, under the same scope
            assertEquals(2, env.purchaseItemRepo.count(PurchaseItemCriteria().withPurchaseId(purchase.id)))
        }
        assertEquals(DBReset.FULANO_ID, env.purchaseRepo.fetchById(purchase.id!!)!!.userId)
        assertEquals(2, env.purchaseItemRepo.count(PurchaseItemCriteria().withPurchaseId(purchase.id)))
    }

    @Test
    fun refusalInTheMiddle_undoesWhatTheSameTransactionWrote() = runBlocking {
        env.loginAs("fulano")
        assertThrows(AccessDeniedException::class.java) {
            runBlocking {
                RestTransactionService(env.transport).required {
                    val purchase = fulanosPurchase()
                    assertTrue(env.purchaseRepo.insert(purchase))
                    // item in an admin purchase: 403
                    env.purchaseItemRepo.insert(item(DBReset.COFFEE_MAKER_ID, Purchase().apply { id = DBReset.ADMIN_FIRST_PURCHASE_ID }))
                }
            }
        }
        assertEquals(0, env.purchaseRepo.count(PurchaseCriteria()))

        env.loginAs("admin")
        assertEquals(2, env.purchaseRepo.count(PurchaseCriteria()))
        assertEquals(3, env.purchaseItemRepo.count(PurchaseItemCriteria()))
    }

    @Test
    fun transactionOfOneUser_cannotBeUsedByAnother() = runBlocking {
        env.loginAs("fulano")
        val txId = Regex("\"txId\":\"([^\"]+)\"").find(env.postJson("/api/tx/begin", """{"txId":"tx-of-fulano"}"""))!!.groupValues[1]
        // the calls inside the block carry the txId (a nested runBlocking would not: it starts a context of its own)
        env.transport.inRemoteTransaction(txId) {
            env.loginAs("beotrano")
            assertFailsWith<AccessDeniedException> { env.transport.postJson("/api/tx/commit", "{}") }
            assertFailsWith<AccessDeniedException> {
                env.purchaseRepo.insert(Purchase())
            }
            env.loginAs("fulano")
            assertTrue("rolledback" in env.transport.postJson("/api/tx/rollback", "{}"))
        }
    }
}
