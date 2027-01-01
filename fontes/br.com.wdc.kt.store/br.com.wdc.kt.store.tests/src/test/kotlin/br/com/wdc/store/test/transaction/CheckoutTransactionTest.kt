package br.com.wdc.store.test.transaction

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.store.domain.StoreTransactions
import br.com.wdc.framework.domain.exception.OfflineException
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.purchase.Purchase
import br.com.wdc.store.domain.purchase.PurchaseCriteria
import br.com.wdc.store.domain.purchase.PurchaseRepository
import br.com.wdc.store.domain.purchaseitem.PurchaseItem
import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.presentation.presenter.restricted.cart.CartManager
import br.com.wdc.store.presentation.presenter.restricted.products.structs.ProductInfo
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.mock.StoreApplicationMock
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlin.time.Clock
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/** The checkout transaction boundary: the purchase and its items commit together, or nothing commits. */
class CheckoutTransactionTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-checkout-tx")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        private const val NO_SUCH_PRODUCT = 987_654L
    }

    private fun product(id: Long, price: Double) = ProductInfo(id = id, name = "p$id", price = price)

    /** The app of a signed-in jdoe: its checkout is the server's action, run here for him. */
    private fun jdoe() = StoreApplicationMock().apply { runBlocking { session.signIn("jdoe", "jdoe").let { startSession(it.user, it.persistentToken) } } }

    private suspend fun purchases() = env.purchaseRepo.count(PurchaseCriteria())

    private suspend fun items() = env.purchaseItemRepo.count(PurchaseItemCriteria())

    private fun aCart() = CartManager().apply {
        addProduct(product(DBReset.COFFEE_MAKER_ID, 200.5), 1)
        addProduct(product(DBReset.WILSON_BALL_ID, 45.30), 2)
    }

    /**
     * Runs [block] with a purchase repository that records the purchase and its items, and then fails: the failure
     * comes after every write of the checkout.
     */
    private suspend fun <T> withACheckoutThatFailsAfterItsWrites(block: suspend () -> T): T {
        val real = PurchaseRepository.BEAN.get()
        PurchaseRepository.BEAN.set(object : PurchaseRepository by real {
            override suspend fun insertForCheckout(purchase: Purchase, checkoutId: String): Long {
                real.insertForCheckout(purchase, checkoutId)
                throw IllegalStateException("fails after the purchase and its items")
            }
        })
        try {
            return block()
        } finally {
            PurchaseRepository.BEAN.set(real)
        }
    }

    @Test
    fun addingMoreOfAProductAlreadyInTheCart_notifiesTheListeners() {
        val cart = CartManager()
        var changes = 0
        cart.addChangeListener { changes++ }
        cart.addProduct(product(DBReset.COFFEE_MAKER_ID, 200.5), 1)
        cart.addProduct(product(DBReset.COFFEE_MAKER_ID, 200.5), 2)
        assertEquals(2, changes, "the header counter depends on the notice in both cases")
        assertEquals(3, cart.getCartItems().single().quantity)
    }

    @Test
    fun repricing_givesEachItemItsCurrentPrice_andDropsTheOnesWhoseProductIsGone() {
        val cart = CartManager().apply {
            addProduct(product(DBReset.COFFEE_MAKER_ID, 200.5), 1)
            addProduct(product(NO_SUCH_PRODUCT, 10.5), 2)
            addProduct(product(DBReset.WILSON_BALL_ID, 30.5), 4)
        }
        var changes = 0
        cart.addChangeListener { changes++ }

        val unchanged = mapOf(DBReset.COFFEE_MAKER_ID to 200.5, NO_SUCH_PRODUCT to 10.5, DBReset.WILSON_BALL_ID to 31.75)
        assertEquals(emptyList<Long>(), cart.reprice(unchanged))
        assertEquals(listOf(200.5, 10.5, 31.75), cart.getCartItems().map { it.price })
        assertEquals(0, changes, "prices are not what the listeners keep: the units and the saved cart")

        val gone = cart.reprice(mapOf(DBReset.COFFEE_MAKER_ID to 199.25, DBReset.WILSON_BALL_ID to 31.75))
        assertEquals(listOf(NO_SUCH_PRODUCT), gone)
        assertEquals(listOf(DBReset.COFFEE_MAKER_ID to 199.25, DBReset.WILSON_BALL_ID to 31.75), cart.getCartItems().map { it.id to it.price })
        assertEquals(1, changes, "an item left: the header counter and the saved cart follow")
        assertEquals(5, cart.getItemCount())
    }

    @Test
    fun aCartHoldsAtLeastOneOfEachProduct_soACheckoutNeverCarriesAZeroQuantity() = runTest {
        val cart = CartManager().apply {
            addProduct(product(DBReset.COFFEE_MAKER_ID, 200.5), 1)
            addProduct(product(DBReset.FLASH_DRIVE_2GB_ID, 16.25), 1)
            // the screen refuses a quantity below one; the cart itself keeps to its range whoever asks
            modifyProductQuantity(DBReset.FLASH_DRIVE_2GB_ID, 0)
        }
        val purchaseId = cart.commit(jdoe().actions)

        val amounts = env.purchaseItemRepo.fetch(PurchaseItemCriteria().withPurchaseId(purchaseId)).map { it.amount }
        assertEquals(listOf(1, 1), amounts)
    }

    @Test
    fun checkout_commitsThePurchaseAndItsItems() = runTest {
        val cart = CartManager().apply {
            addProduct(product(DBReset.COFFEE_MAKER_ID, 200.5), 1)
            addProduct(product(DBReset.FLASH_DRIVE_2GB_ID, 16.25), 3)
        }
        val purchaseId = cart.commit(jdoe().actions)

        assertNotNull(purchaseId)
        assertEquals(DBReset.JOHN_DOE_ID, env.purchaseRepo.fetchById(purchaseId!!)!!.userId)
        assertEquals(2, env.purchaseItemRepo.count(PurchaseItemCriteria().withPurchaseId(purchaseId)))
        assertEquals(0, cart.getSize())
    }

    @Test
    fun failureInTheMiddleOfTheCheckout_leavesNoOrphanPurchase() = runTest {
        val cart = aCart()

        withACheckoutThatFailsAfterItsWrites {
            assertThrows(ApiException::class.java) { runBlocking { cart.commit(jdoe().actions) } }
                .also { assertSame(Api.Error.INTERNAL, it.error, "a failure the action does not declare is the server's") }
        }

        assertEquals(2, purchases(), "the purchase was stored without its items")
        assertEquals(3, items(), "an item of a purchase that did not complete was left behind")
        assertEquals(2, cart.getSize(), "the cart was emptied without the purchase having happened")
    }

    @Test
    fun withoutTheTransactionBoundary_theSameFailureWouldLeaveAnOrphan() = runTest {
        // proof that the test above discriminates: with a service that opens no transaction, each write commits on its own
        val transactions = StoreTransactions.BEAN.get()
        StoreTransactions.BEAN.set(NoTransactions)
        try {
            withACheckoutThatFailsAfterItsWrites {
                assertThrows(ApiException::class.java) { runBlocking { aCart().commit(jdoe().actions) } }
                    .also { assertSame(Api.Error.INTERNAL, it.error, "a failure the action does not declare is the server's") }
            }
        } finally {
            StoreTransactions.BEAN.set(transactions)
        }
        assertEquals(3, purchases())
        assertEquals(5, items())
    }

    @Test
    fun repositories_joinTheTransactionOfTheUseCase() = runTest {
        val purchase = Purchase().apply { buyDate = Clock.System.now(); user = User().apply { id = DBReset.JOHN_DOE_ID } }

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                StoreTransactions.BEAN.get().required {
                    assertTrue(env.purchaseRepo.insert(purchase))
                    assertTrue(
                        env.purchaseItemRepo.insert(
                            PurchaseItem().apply {
                                this.purchase = purchase
                                product = Product().apply { id = DBReset.COFFEE_MAKER_ID }
                                amount = 1
                                price = 200.5
                            }
                        )
                    )
                    // whoever is in the transaction sees what it wrote
                    assertEquals(3, purchases())
                    assertEquals(4, items())
                    error("desiste")
                }
            }
        }

        assertEquals(2, purchases())
        assertEquals(3, items())
    }

    /**
     * The purchase is recorded but its answer is lost on the way back (the network fails after the server's commit):
     * the cart stays full, and buying it again is the same purchase, not a second one.
     */
    @Test
    fun aCheckoutWhoseAnswerIsLost_isBoughtOnceWhenTriedAgain() = runTest {
        val app = jdoe()
        val real = app.runner
        var lose = true
        app.runner = object : ActionRunner {
            override suspend fun <O> run(action: ApiAction<O>): O {
                val answer = real.run(action)
                if (lose) {
                    lose = false
                    throw OfflineException(java.io.IOException("the answer is lost"))
                }
                return answer
            }
        }
        val cart = aCart()

        assertThrows(OfflineException::class.java) { runBlocking { cart.commit(app.actions) } }
        assertEquals(3, purchases(), "the server made the purchase")
        assertEquals(2, cart.getSize(), "the cart, told of a failure, is still full")

        val purchaseId = cart.commit(app.actions)
        assertEquals(3, purchases(), "tried again: the purchase it made, not another")
        assertEquals(5, items())
        assertEquals(DBReset.JOHN_DOE_ID, env.purchaseRepo.fetchById(purchaseId)!!.userId)
        assertEquals(0, cart.getSize())
    }

    /** A cart that changed after a failed attempt is another purchase: its id is not the attempt's. */
    @Test
    fun aCartChangedAfterAFailedAttempt_isAnotherPurchase() = runTest {
        val app = jdoe()
        val real = app.runner
        var lose = true
        app.runner = object : ActionRunner {
            override suspend fun <O> run(action: ApiAction<O>): O {
                val answer = real.run(action)
                if (lose) {
                    lose = false
                    throw OfflineException(java.io.IOException("the answer is lost"))
                }
                return answer
            }
        }
        val cart = aCart()
        assertThrows(OfflineException::class.java) { runBlocking { cart.commit(app.actions) } }

        cart.addProduct(product(DBReset.WILSON_BALL_ID, 45.30), 1)
        cart.commit(app.actions)
        assertEquals(4, purchases(), "the changed cart was bought too")
    }

    @Test
    fun rollbackOnly_discardsTheWorkWithoutAnException() = runTest {
        StoreTransactions.BEAN.get().required { tx ->
            env.purchaseRepo.insert(Purchase().apply { buyDate = Clock.System.now(); user = User().apply { id = DBReset.JOHN_DOE_ID } })
            tx.setRollbackOnly()
        }
        assertEquals(2, purchases())
    }
}

/** A service that opens no transaction: each write commits on its own. */
private object NoTransactions : br.com.wdc.framework.domain.transaction.TransactionService {
    private val context = object : br.com.wdc.framework.domain.transaction.TransactionContext {
        override fun setRollbackOnly() {}
        override fun isRollbackOnly() = false
        override fun isActive() = false
    }
    override suspend fun <T> required(work: suspend (br.com.wdc.framework.domain.transaction.TransactionContext) -> T): T = work(context)
    override suspend fun <T> requiresNew(work: suspend (br.com.wdc.framework.domain.transaction.TransactionContext) -> T): T = work(context)
    override suspend fun <T> mandatory(work: suspend (br.com.wdc.framework.domain.transaction.TransactionContext) -> T): T = work(context)
    override suspend fun <T> supports(work: suspend (br.com.wdc.framework.domain.transaction.TransactionContext) -> T): T = work(context)
    override suspend fun <T> notSupported(work: suspend (br.com.wdc.framework.domain.transaction.TransactionContext) -> T): T = work(context)
    override suspend fun <T> never(work: suspend (br.com.wdc.framework.domain.transaction.TransactionContext) -> T): T = work(context)
    override suspend fun afterCommit(task: suspend () -> Unit) = task()
}
