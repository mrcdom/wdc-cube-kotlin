package br.com.wdc.store.test.presentation

import br.com.wdc.framework.commons.storage.InMemoryClientStorage
import br.com.wdc.framework.cube.AlertSeverity
import br.com.wdc.framework.domain.exception.OfflineException
import br.com.wdc.framework.domain.pagination.Page
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.product.ProductRepository
import br.com.wdc.store.domain.purchase.Purchase
import br.com.wdc.store.domain.purchase.PurchaseCriteria
import br.com.wdc.store.domain.purchase.PurchaseRepository
import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria
import br.com.wdc.store.presentation.StorageKeys
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.cartRemoveQuestion
import br.com.wdc.store.presentation.i18n.errorCartPricesChanged
import br.com.wdc.store.presentation.i18n.errorDatabaseOffline
import br.com.wdc.store.presentation.i18n.errorCartEmptyPurchase
import br.com.wdc.store.presentation.i18n.errorCartQuantityBelowOne
import br.com.wdc.store.presentation.i18n.errorCartQuantityMalformed
import br.com.wdc.store.presentation.i18n.errorCartProductNotFound
import br.com.wdc.store.presentation.i18n.errorCartQuantityAboveMaximum
import br.com.wdc.store.presentation.presenter.open.login.LoginKeys
import br.com.wdc.store.presentation.presenter.restricted.cart.CartKeys
import br.com.wdc.store.presentation.presenter.restricted.cart.CartManager
import br.com.wdc.store.presentation.presenter.restricted.cart.CartScope
import br.com.wdc.store.presentation.presenter.restricted.home.HomePresenter
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.mock.StoreApplicationMock
import br.com.wdc.store.test.mock.viewimpl.CartViewMock
import br.com.wdc.store.test.mock.viewimpl.LoginViewMock
import br.com.wdc.store.test.mock.viewimpl.ProductViewMock
import br.com.wdc.store.test.mock.viewimpl.ReceiptViewMock
import br.com.wdc.store.test.mock.viewimpl.RestrictedViewMock
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/** The cart's rows: one per product, each with its own actions, following the cart as it changes. */
class CartRowsTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-cart-rows")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    private val app = StoreApplicationMock()
    private val purchases: PurchaseRepository = PurchaseRepository.BEAN.get()
    private val products: ProductRepository = ProductRepository.BEAN.get()

    @AfterEach
    fun tearDown() {
        PurchaseRepository.BEAN.set(purchases)
        ProductRepository.BEAN.set(products)
        app.release()
    }

    /** The purchases' repository when the database goes away right after a purchase is recorded. */
    private class GoneAfterAPurchase(
        private val real: PurchaseRepository,
        /** Whether the purchase just made can still be read (its receipt). */
        private val receiptReads: Boolean,
    ) : PurchaseRepository by real {
        private var gone = false

        override suspend fun insertForCheckout(purchase: Purchase, checkoutId: String): Long =
            real.insertForCheckout(purchase, checkoutId).also { gone = true }

        override suspend fun fetchPage(criteria: PurchaseCriteria, page: Int, pageSize: Int): Page<Purchase> {
            if (gone) throw OfflineException(null)
            return real.fetchPage(
                criteria = criteria,
                page = page,
                pageSize = pageSize,
            )
        }

        override suspend fun fetch(criteria: PurchaseCriteria, offset: Int, limit: Int): List<Purchase> {
            if (gone && !receiptReads) throw OfflineException(null)
            return real.fetch(
                criteria = criteria,
                offset = offset,
                limit = limit,
            )
        }
    }

    private fun home() = RestrictedViewMock.cast(app.getRootView()!!.contentView)

    private fun cart(): CartScope = CartViewMock.cast(home().contentView).scope

    private suspend fun signInAsAdmin() {
        LoginKeys(app).flip()
        val login = LoginViewMock.cast(app.getRootView()!!.contentView)
        login.scope.userName = "admin"
        login.scope.onEnter(login.scope.userName, "admin")
        home()
    }

    /** Adds the product to the cart, which leaves the user in the cart. */
    private suspend fun add(productId: Long, quantity: Int) {
        home().getProductsPanelScope().onOpenProduct(productId)
        ProductViewMock.cast(home().contentView).scope.onAddToCart(quantity)
    }

    private suspend fun priceOf(productId: Long): Double = env.productRepo.fetchById(productId)!!.price!!

    /** The store changes what a product costs, while it sits in a cart. */
    private suspend fun reprice(productId: Long, price: Double) {
        val changed = Product().apply {
            id = productId
            this.price = price
        }
        assertTrue(env.productRepo.update(changed))
    }

    private suspend fun purchasesOfAdmin(): Int = env.purchaseRepo.count(PurchaseCriteria().withUserId(DBReset.ADMIN_ID))

    /** The products' repository with the database gone for whoever reads a list of them. */
    private class ProductsThatCannotBeListed(private val real: ProductRepository) : ProductRepository by real {
        override suspend fun fetch(criteria: ProductCriteria, offset: Int, limit: Int): List<Product> =
            throw OfflineException(null)
    }

    @Test
    fun aRow_showsItsProduct_andTheCartItsTotal() {
        runBlocking {
            signInAsAdmin()
            add(productId = DBReset.WILSON_BALL_ID, quantity = 2)
            add(productId = DBReset.FLASH_DRIVE_2GB_ID, quantity = 1)

            val cart = cart()
            assertEquals(listOf(DBReset.WILSON_BALL_ID, DBReset.FLASH_DRIVE_2GB_ID), cart.rows.map { it.id })
            val ball = cart.rows[0]
            assertEquals(env.productRepo.fetchById(DBReset.WILSON_BALL_ID)!!.name, ball.name)
            assertEquals(priceOf(DBReset.WILSON_BALL_ID), ball.price, 1e-9)
            assertEquals(2, ball.quantity)
            assertEquals("image/product/${DBReset.WILSON_BALL_ID}.png", ball.image)

            val expected = 2 * priceOf(DBReset.WILSON_BALL_ID) + priceOf(DBReset.FLASH_DRIVE_2GB_ID)
            assertEquals(expected, cart.total, 1e-9)
            assertEquals(3, home().scope.cartItemCount, "units, not rows")
        }
    }

    @Test
    fun removingOneOfTwoRows_keepsTheOtherOne_andTheUserInTheCart() {
        runBlocking {
            signInAsAdmin()
            add(productId = DBReset.WILSON_BALL_ID, quantity = 2)
            add(productId = DBReset.FLASH_DRIVE_2GB_ID, quantity = 1)
            val cart = cart()
            val ball = cart.rows[0]
            val flashDrive = cart.rows[1]

            ball.onRemove()
            assertEquals(Message.cartRemoveQuestion("Wilson Ball"), app.question.message)
            assertEquals(2, cart.rows.size, "nothing is removed before the user confirms")
            app.answer(true)

            assertSame(cart, cart(), "still in the cart")
            assertEquals(1, cart.rows.size)
            assertSame(flashDrive, cart.rows.single(), "the row that stays is the same one")
            assertEquals(priceOf(DBReset.FLASH_DRIVE_2GB_ID), cart.total, 1e-9)
            assertEquals(1, home().scope.cartItemCount)
            assertNull(cart.error)
        }
    }

    @Test
    fun removingTheLastRow_takesTheUserBackToTheHome() {
        runBlocking {
            signInAsAdmin()
            add(productId = DBReset.WILSON_BALL_ID, quantity = 1)

            cart().rows.single().onRemove()
            app.answer(true)

            assertNull(home().contentView, "an empty cart is not shown")
            assertEquals(0, home().scope.cartItemCount)
            assertEquals(0, app.cart!!.getSize())
        }
    }

    @Test
    fun aQuantityOfOne_isTheLeastARowAccepts() {
        runBlocking {
            signInAsAdmin()
            add(productId = DBReset.WILSON_BALL_ID, quantity = 3)
            val cart = cart()
            val row = cart.rows.single()

            row.onModifyQuantity(1)

            assertNull(cart.error)
            assertEquals(1, row.quantity)
            assertEquals(priceOf(DBReset.WILSON_BALL_ID), cart.total, 1e-9)
            assertEquals(1, home().scope.cartItemCount)

            row.onModifyQuantity(0)

            assertEquals(1, cart.error?.code)
            assertEquals(Message.errorCartQuantityBelowOne(), cart.error?.message)
            assertEquals(1, row.quantity, "refused: the row keeps what it had")
            assertEquals(1, home().scope.cartItemCount)
        }
    }

    @Test
    fun aQuantityTakenAsAsked_clearsTheMessageOfAnEarlierOne_withoutWaitingForItsTimer() {
        runBlocking {
            signInAsAdmin()
            add(productId = DBReset.WILSON_BALL_ID, quantity = 3)
            val cart = cart()
            val row = cart.rows.single()

            row.onModifyQuantity(0)
            assertEquals(1, cart.error?.code)

            row.onModifyQuantity(2)

            assertNull(cart.error, "the quantity now on screen is the one asked: the refusal no longer applies")
            assertEquals(2, row.quantity)
        }
    }

    @Test
    fun aQuantityThatDidNotCome_isRefused_andSoIsTheOneOfARowAlreadyRemoved() {
        runBlocking {
            signInAsAdmin()
            add(productId = DBReset.WILSON_BALL_ID, quantity = 2)
            add(productId = DBReset.FLASH_DRIVE_2GB_ID, quantity = 1)
            val cart = cart()
            val ball = cart.rows[0]
            val flashDrive = cart.rows[1]

            flashDrive.onModifyQuantity(null)

            assertEquals(6, cart.error?.code)
            assertEquals(Message.errorCartQuantityMalformed(), cart.error?.message)
            assertEquals(1, flashDrive.quantity)

            // a view still showing a row whose product has left the cart
            ball.onRemove()
            app.answer(true)
            ball.onModifyQuantity(5)

            assertEquals(2, cart.error?.code)
            assertEquals(Message.errorCartProductNotFound(), cart.error?.message)
            assertSame(flashDrive, cart.rows.single())
            assertEquals(1, home().scope.cartItemCount)

            // and removing it again changes nothing, nor asks
            ball.onRemove()
            assertNull(app.rootScope.dialog)

            assertSame(cart, cart(), "still in the cart")
            assertSame(flashDrive, cart.rows.single())
        }
    }

    @Test
    fun buyingAnEmptyCart_recordsNoPurchase() {
        runBlocking {
            signInAsAdmin()
            val before = env.purchaseRepo.count(PurchaseCriteria())
            CartKeys(app).flip()
            val cart = cart()

            cart.onBuy()

            assertEquals(3, cart.error?.code)
            assertEquals(Message.errorCartEmptyPurchase(), cart.error?.message)
            assertEquals(before, env.purchaseRepo.count(PurchaseCriteria()))
            assertSame(cart, cart(), "the user stays in the cart, told why")
        }
    }

    @Test
    fun buying_recordsWhatWasInTheCart_emptiesIt_andShowsItsReceipt() {
        runBlocking {
            signInAsAdmin()
            add(productId = DBReset.WILSON_BALL_ID, quantity = 2)
            add(productId = DBReset.FLASH_DRIVE_2GB_ID, quantity = 1)
            val total = cart().total
            val purchasesBefore = env.purchaseRepo.fetch(PurchaseCriteria().withUserId(DBReset.ADMIN_ID)).map { it.id }
            assertNotNull(app.clientSessionStore().get(StorageKeys.CART))

            cart().onBuy()

            val receipt = ReceiptViewMock.cast(home().contentView).scope
            assertTrue(receipt.notifySuccess, "it comes right after the purchase")
            assertEquals(total, receipt.receipt!!.total!!, 1e-9)
            assertEquals(listOf(2, 1), receipt.receipt!!.items.map { it.quantity })

            val made = env.purchaseRepo.fetch(PurchaseCriteria().withUserId(DBReset.ADMIN_ID)).map { it.id } - purchasesBefore.toSet()
            assertEquals(1, made.size, "one purchase, of the user signed in")
            val items = env.purchaseItemRepo.fetch(PurchaseItemCriteria().withPurchaseId(made.single()))
            assertEquals(
                setOf(DBReset.WILSON_BALL_ID to 2, DBReset.FLASH_DRIVE_2GB_ID to 1),
                items.map { it.productId to it.amount }.toSet(),
            )

            assertEquals(0, app.cart!!.getSize())
            assertEquals(0, home().scope.cartItemCount)
            assertNull(app.clientSessionStore().get(StorageKeys.CART), "the cart kept for a reload went with it")
        }
    }

    @Test
    fun aPriceThatChangedSinceTheProductWentIn_isShownAndNotBought_untilTheUserBuysAgain() {
        runBlocking {
            signInAsAdmin()
            add(productId = DBReset.WILSON_BALL_ID, quantity = 2)
            add(productId = DBReset.FLASH_DRIVE_2GB_ID, quantity = 1)
            val cart = cart()
            val ball = cart.rows[0]
            val flashDrive = cart.rows[1]
            val flashDrivePrice = flashDrive.price
            val before = purchasesOfAdmin()
            val dearer = ball.price + 1.25
            reprice(
                productId = DBReset.WILSON_BALL_ID,
                price = dearer,
            )

            cart.onBuy()

            assertEquals(before, purchasesOfAdmin(), "nothing is bought at a total the user never saw")
            assertSame(cart, cart(), "still in the cart")
            assertNull(cart.error)
            val told = app.closeAlert()
            assertEquals(AlertSeverity.WARNING, told.severity)
            assertEquals(Message.errorCartPricesChanged(), told.message)
            assertSame(ball, cart.rows[0], "the rows are the same ones, repainted")
            assertEquals(dearer, ball.price, 1e-9)
            assertEquals(flashDrivePrice, flashDrive.price, 1e-9)
            assertEquals(2 * dearer + flashDrivePrice, cart.total, 1e-9)
            assertEquals(3, home().scope.cartItemCount)
            val shown = cart.total

            // the user saw the new total, and confirms
            cart.onBuy()

            assertEquals(before + 1, purchasesOfAdmin())
            val receipt = ReceiptViewMock.cast(home().contentView).scope
            assertEquals(shown, receipt.receipt!!.total!!, 1e-9, "charged what was on screen")
            assertEquals(0, app.cart!!.getSize())
        }
    }

    @Test
    fun pricesThatChangedButAddUpToTheTotalShown_areBoughtWithNoNotice() {
        runBlocking {
            signInAsAdmin()
            add(productId = DBReset.WILSON_BALL_ID, quantity = 1)
            add(productId = DBReset.FLASH_DRIVE_2GB_ID, quantity = 1)
            val cart = cart()
            val shown = cart.total
            val before = purchasesOfAdmin()
            reprice(
                productId = DBReset.WILSON_BALL_ID,
                price = cart.rows[0].price + 1.0,
            )
            reprice(
                productId = DBReset.FLASH_DRIVE_2GB_ID,
                price = cart.rows[1].price - 1.0,
            )

            cart.onBuy()

            assertNull(cart.error, "the user is told only when the total on screen is not what will be charged")
            assertEquals(before + 1, purchasesOfAdmin())
            assertEquals(shown, ReceiptViewMock.cast(home().contentView).scope.receipt!!.total!!, 1e-9)
        }
    }

    @Test
    fun aProductThatNoLongerExists_leavesTheCartInsteadOfBeingBought_andTheRestIsBoughtOnTheNextTry() {
        runBlocking {
            val shortLived = Product().apply {
                name = "Short-lived"
                price = 12.5
                description = "Withdrawn while in a cart"
            }
            assertTrue(env.productRepo.insert(shortLived))
            signInAsAdmin()
            add(productId = DBReset.WILSON_BALL_ID, quantity = 2)
            add(productId = shortLived.id!!, quantity = 3)
            val cart = cart()
            val ball = cart.rows[0]
            val before = purchasesOfAdmin()
            assertEquals(1, env.productRepo.delete(ProductCriteria().withProductId(shortLived.id)))

            cart.onBuy()

            assertEquals(before, purchasesOfAdmin())
            assertSame(cart, cart(), "still in the cart")
            assertEquals(2, cart.error?.code)
            assertEquals(Message.errorCartProductNotFound(), cart.error?.message)
            assertSame(ball, cart.rows.single(), "what cannot be bought is no longer there")
            assertEquals(2 * priceOf(DBReset.WILSON_BALL_ID), cart.total, 1e-9)
            assertEquals(2, home().scope.cartItemCount)
            assertEquals(
                CartManager.Snapshot(
                    userId = DBReset.ADMIN_ID,
                    quantities = mapOf(DBReset.WILSON_BALL_ID to 2),
                ),
                CartManager.Snapshot.parse(app.clientSessionStore().get(StorageKeys.CART)),
                "nor in the cart kept for a reload",
            )

            cart.onBuy()

            assertEquals(before + 1, purchasesOfAdmin())
            assertEquals(listOf(2), ReceiptViewMock.cast(home().contentView).scope.receipt!!.items.map { it.quantity })
        }
    }

    @Test
    fun whenThePricesCannotBeReadAgain_nothingIsBought_andTheCartStaysAsItWas() {
        runBlocking {
            signInAsAdmin()
            add(productId = DBReset.WILSON_BALL_ID, quantity = 2)
            val cart = cart()
            val shown = cart.total
            val before = purchasesOfAdmin()
            ProductRepository.BEAN.set(ProductsThatCannotBeListed(products))

            cart.onBuy()

            assertEquals(before, purchasesOfAdmin())
            assertEquals(4, cart.error?.code)
            assertEquals(Message.errorDatabaseOffline(), cart.error?.message)
            assertEquals(shown, cart.total, 1e-9)
            assertEquals(2, cart.rows.single().quantity)
        }
    }

    @Test
    fun aPurchaseRecorded_isMade_evenWhenTheHomeCannotReloadItsPanelsAfterIt() {
        runBlocking {
            signInAsAdmin()
            // the panel knows how many purchases it fits: the home reloads it after every purchase
            home().getPurchasesPanelScope().onItemSizeCapacityChanged(5)
            add(productId = DBReset.WILSON_BALL_ID, quantity = 2)
            val before = purchases.count(PurchaseCriteria().withUserId(DBReset.ADMIN_ID))
            val cart = cart()
            PurchaseRepository.BEAN.set(
                GoneAfterAPurchase(
                    real = purchases,
                    receiptReads = true,
                ),
            )

            cart.onBuy()

            assertEquals(before + 1, purchases.count(PurchaseCriteria().withUserId(DBReset.ADMIN_ID)))
            assertNull(cart.error, "nothing tells the user to try again: that would buy it all twice")
            assertTrue(ReceiptViewMock.cast(home().contentView).scope.notifySuccess)
            assertEquals(0, app.cart!!.getSize())
            assertEquals(0, home().scope.cartItemCount)
        }
    }

    @Test
    fun whenTheReceiptOfAPurchaseJustMadeCannotBeShown_theCartOnScreenIsEmpty_andNothingSaysTryAgain() {
        runBlocking {
            signInAsAdmin()
            add(productId = DBReset.WILSON_BALL_ID, quantity = 2)
            val before = purchases.count(PurchaseCriteria().withUserId(DBReset.ADMIN_ID))
            val cart = cart()
            PurchaseRepository.BEAN.set(
                GoneAfterAPurchase(
                    real = purchases,
                    receiptReads = false,
                ),
            )

            cart.onBuy()

            assertEquals(before + 1, purchases.count(PurchaseCriteria().withUserId(DBReset.ADMIN_ID)))
            assertSame(cart, cart(), "the receipt could not be shown: still in the cart")
            assertTrue(cart.rows.isEmpty(), "what was bought is no longer there to buy again")
            assertEquals(0.0, cart.total, 1e-9)
            assertNotEquals(4, cart.error?.code, "the purchase did not fail")
            assertNotNull(app.rootScope.errorMessage, "the failure to show the receipt is told as what it is")
        }
    }

    @Test
    fun aRow_neverHoldsMoreThanTheMostACartTakes_howeverMuchIsAsked() {
        runBlocking {
            signInAsAdmin()
            add(productId = DBReset.WILSON_BALL_ID, quantity = Int.MAX_VALUE)
            add(productId = DBReset.WILSON_BALL_ID, quantity = Int.MAX_VALUE)

            val row = cart().rows.single()
            assertEquals(CartManager.MAX_QUANTITY, row.quantity)
            assertEquals(CartManager.MAX_QUANTITY, home().scope.cartItemCount)

            row.onModifyQuantity(5)
            row.onModifyQuantity(Int.MAX_VALUE)

            assertEquals(CartManager.MAX_QUANTITY, row.quantity)
            assertEquals(CartManager.MAX_QUANTITY * priceOf(DBReset.WILSON_BALL_ID), cart().total, 1e-6)
            assertEquals(CartManager.MAX_QUANTITY, home().scope.cartItemCount)
        }
    }

    // :: The most a cart takes of one product

    @Test
    fun exactlyTheMostACartTakes_isKept_andNothingIsSaid() {
        runBlocking {
            signInAsAdmin()
            add(productId = DBReset.WILSON_BALL_ID, quantity = CartManager.MAX_QUANTITY)

            val row = cart().rows.single()
            assertEquals(CartManager.MAX_QUANTITY, row.quantity)
            assertNull(cart().error, "the most is still within what a cart takes")

            row.onModifyQuantity(5)
            row.onModifyQuantity(CartManager.MAX_QUANTITY)

            assertEquals(CartManager.MAX_QUANTITY, row.quantity)
            assertNull(cart().error)
        }
    }

    @Test
    fun aRowAskedForMoreThanTheMost_staysAtTheMost_andTheUserIsToldWhichItIs() {
        runBlocking {
            signInAsAdmin()
            add(productId = DBReset.WILSON_BALL_ID, quantity = 2)
            val row = cart().rows.single()

            row.onModifyQuantity(CartManager.MAX_QUANTITY + 1)

            assertEquals(CartManager.MAX_QUANTITY, row.quantity)
            assertEquals(CartManager.MAX_QUANTITY * priceOf(DBReset.WILSON_BALL_ID), cart().total, 1e-6)
            assertEquals(CartManager.MAX_QUANTITY, home().scope.cartItemCount)
            assertEquals(8, cart().error?.code)
            assertEquals(Message.errorCartQuantityAboveMaximum(CartManager.MAX_QUANTITY), cart().error?.message)
            assertEquals(
                mapOf("max" to CartManager.MAX_QUANTITY.toString()),
                cart().error!!.message.args,
                "the notice carries the maximum: the views do not know it",
            )
        }
    }

    @Test
    fun addingFromTheProductScreen_pastTheMost_leavesTheRowAtTheMost_andTheCartItOpensTellsTheUser() {
        runBlocking {
            signInAsAdmin()
            add(productId = DBReset.WILSON_BALL_ID, quantity = CartManager.MAX_QUANTITY - 1)
            assertNull(cart().error, "one short of the most: nothing to tell")

            add(productId = DBReset.WILSON_BALL_ID, quantity = 2)

            // adding leaves the product for the cart: that is where the user is looking, so that is where it is told
            val cart = cart()
            assertEquals(CartManager.MAX_QUANTITY, cart.rows.single().quantity)
            assertEquals(CartManager.MAX_QUANTITY, home().scope.cartItemCount)
            assertEquals(8, cart.error?.code)
            assertEquals(Message.errorCartQuantityAboveMaximum(CartManager.MAX_QUANTITY), cart.error?.message)
        }
    }

    @Test
    fun theNoticeOfALimitedAddition_comesWithThatAddition_notWithTheNextOne() {
        runBlocking {
            signInAsAdmin()
            add(productId = DBReset.WILSON_BALL_ID, quantity = CartManager.MAX_QUANTITY + 1)
            assertEquals(8, cart().error?.code)

            add(productId = DBReset.FLASH_DRIVE_2GB_ID, quantity = 1)

            assertEquals(2, cart().rows.size)
            assertNull(cart().error, "this addition was kept whole")
        }
    }

    @Test
    fun aSavedCartWithMoreThanTheMost_comesBackAtTheMost_andNobodyIsToldOfWhatTheyDidNotAsk() {
        runBlocking {
            // what the session kept was written by an older version, or by hand: no screen asks for this much
            val session = InMemoryClientStorage()
            val saved = CartManager.Snapshot(
                userId = DBReset.ADMIN_ID,
                quantities = mapOf(DBReset.WILSON_BALL_ID to CartManager.MAX_QUANTITY + 1, DBReset.FLASH_DRIVE_2GB_ID to 3),
            )
            session.set(StorageKeys.CART, saved.format())
            val reloaded = StoreApplicationMock(session)
            try {
                LoginKeys(reloaded).flip()
                val login = LoginViewMock.cast(reloaded.getRootView()!!.contentView)
                login.scope.userName = "admin"
                login.scope.onEnter(login.scope.userName, "admin")
                CartKeys(reloaded).flip()

                val home = RestrictedViewMock.cast(reloaded.getRootView()!!.contentView)
                val cart = CartViewMock.cast(home.contentView).scope
                assertEquals(
                    listOf(DBReset.WILSON_BALL_ID to CartManager.MAX_QUANTITY, DBReset.FLASH_DRIVE_2GB_ID to 3),
                    cart.rows.map { it.id to it.quantity },
                )
                assertEquals(CartManager.MAX_QUANTITY + 3, home.scope.cartItemCount)
                assertNull(cart.error)
            } finally {
                reloaded.release()
            }
        }
    }
}
