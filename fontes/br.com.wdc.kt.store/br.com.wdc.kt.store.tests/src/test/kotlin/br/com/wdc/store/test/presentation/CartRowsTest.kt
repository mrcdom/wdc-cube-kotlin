package br.com.wdc.store.test.presentation

import br.com.wdc.store.domain.purchase.PurchaseCriteria
import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.errorEmptyCartPurchase
import br.com.wdc.store.presentation.i18n.errorItemQuantityBelowOne
import br.com.wdc.store.presentation.i18n.errorMalformedQuantity
import br.com.wdc.store.presentation.i18n.errorProductNotInDatabase
import br.com.wdc.store.presentation.presenter.open.login.LoginKeys
import br.com.wdc.store.presentation.presenter.restricted.cart.CartKeys
import br.com.wdc.store.presentation.presenter.restricted.cart.CartScope
import br.com.wdc.store.presentation.presenter.restricted.home.HomePresenter
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.mock.RootPresenterMock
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

    private val app = RootPresenterMock()

    @AfterEach
    fun tearDown() {
        app.release()
    }

    private fun home() = RestrictedViewMock.cast(app.getRootView()!!.contentView)

    private fun cart(): CartScope = CartViewMock.cast(home().contentView).scope

    private suspend fun signInAsAdmin() {
        LoginKeys(app).flip()
        val login = LoginViewMock.cast(app.getRootView()!!.contentView)
        login.scope.userName = "admin"
        login.scope.password = "admin"
        login.scope.onEnter()
        home()
    }

    /** Adds the product to the cart, which leaves the user in the cart. */
    private suspend fun add(productId: Long, quantity: Int) {
        home().getProductsPanelScope().onOpenProduct(productId)
        ProductViewMock.cast(home().contentView).scope.onAddToCart(quantity)
    }

    private suspend fun priceOf(productId: Long): Double = env.productRepo.fetchById(productId)!!.price!!

    @Test
    fun aRow_showsItsProduct_andTheCartItsTotal() {
        runBlocking {
            signInAsAdmin()
            add(productId = DBReset.WILSON_BALL_ID, quantity = 2)
            add(productId = DBReset.FLASH_DRIVE_2GB_ID, quantity = 1)

            val cart = cart()
            assertEquals(listOf(DBReset.WILSON_BALL_ID, DBReset.FLASH_DRIVE_2GB_ID), cart.rows.map { it.productId })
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

            assertSame(cart, cart(), "still in the cart")
            assertEquals(1, cart.rows.size)
            assertSame(flashDrive, cart.rows.single(), "the row that stays is the same one")
            assertEquals(priceOf(DBReset.FLASH_DRIVE_2GB_ID), cart.total, 1e-9)
            assertEquals(1, home().scope.cartItemCount)
            assertEquals(0, cart.errorCode)
        }
    }

    @Test
    fun removingTheLastRow_takesTheUserBackToTheHome() {
        runBlocking {
            signInAsAdmin()
            add(productId = DBReset.WILSON_BALL_ID, quantity = 1)

            cart().rows.single().onRemove()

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

            assertEquals(0, cart.errorCode)
            assertEquals(1, row.quantity)
            assertEquals(priceOf(DBReset.WILSON_BALL_ID), cart.total, 1e-9)
            assertEquals(1, home().scope.cartItemCount)

            row.onModifyQuantity(0)

            assertEquals(1, cart.errorCode)
            assertEquals(Message.errorItemQuantityBelowOne(), cart.errorMessage)
            assertEquals(1, row.quantity, "refused: the row keeps what it had")
            assertEquals(1, home().scope.cartItemCount)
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

            assertEquals(6, cart.errorCode)
            assertEquals(Message.errorMalformedQuantity(), cart.errorMessage)
            assertEquals(1, flashDrive.quantity)

            // a view still showing a row whose product has left the cart
            ball.onRemove()
            ball.onModifyQuantity(5)

            assertEquals(2, cart.errorCode)
            assertEquals(Message.errorProductNotInDatabase(), cart.errorMessage)
            assertSame(flashDrive, cart.rows.single())
            assertEquals(1, home().scope.cartItemCount)

            // and removing it again changes nothing
            ball.onRemove()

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

            assertEquals(3, cart.errorCode)
            assertEquals(Message.errorEmptyCartPurchase(), cart.errorMessage)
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
            assertNotNull(app.sessionStorage.getString(HomePresenter.CART_KEY))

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
            assertNull(app.sessionStorage.getString(HomePresenter.CART_KEY), "the cart kept for a reload went with it")
        }
    }
}
