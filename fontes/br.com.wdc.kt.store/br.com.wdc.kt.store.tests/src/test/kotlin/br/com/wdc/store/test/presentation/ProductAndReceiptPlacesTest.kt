package br.com.wdc.store.test.presentation

import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.errorCartQuantityMalformed
import br.com.wdc.store.presentation.i18n.errorHomeProductNotFound
import br.com.wdc.store.presentation.i18n.errorHomeProductRequired
import br.com.wdc.store.presentation.i18n.errorCartQuantityAtLeastOne
import br.com.wdc.store.presentation.i18n.errorHomeReceiptNotFound
import br.com.wdc.store.presentation.i18n.errorHomeReceiptRequired
import br.com.wdc.store.presentation.presenter.open.login.LoginKeys
import br.com.wdc.store.presentation.presenter.restricted.products.ProductKeys
import br.com.wdc.store.presentation.presenter.restricted.receipt.ReceiptKeys
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.mock.StoreApplicationMock
import br.com.wdc.store.test.mock.viewimpl.LoginViewMock
import br.com.wdc.store.test.mock.viewimpl.ProductViewMock
import br.com.wdc.store.test.mock.viewimpl.ReceiptViewMock
import br.com.wdc.store.test.mock.viewimpl.RestrictedViewMock
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.toLocalDateTime
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * The product and the receipt, the two places the home opens by an id: what the id may be, what the screen shows for
 * it, and what a reused screen does when the address names another one.
 */
class ProductAndReceiptPlacesTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-product-receipt")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    private val app = StoreApplicationMock()

    @AfterEach
    fun tearDown() {
        app.release()
    }

    private fun home() = RestrictedViewMock.cast(app.getRootView()!!.contentView)

    private suspend fun signIn(user: String) {
        LoginKeys(app).flip()
        val login = LoginViewMock.cast(app.getRootView()!!.contentView)
        login.scope.userName = user
        login.scope.onEnter(login.scope.userName, user)
        home()
    }

    // :: Opening by id, from the home

    @Test
    fun anIdOfZero_orNone_opensNothing_andTheHomeSaysTheCodeIsRequired() {
        runBlocking {
            signIn("admin")

            home().getProductsPanelScope().onOpenProduct(0L)
            assertEquals(6, home().scope.error?.code)
            assertEquals(Message.errorHomeProductRequired(), home().scope.error?.message)
            assertNull(home().contentView)

            home().scope.error = null
            home().getProductsPanelScope().onOpenProduct(null)
            assertEquals(6, home().scope.error?.code)

            home().getPurchasesPanelScope().onOpenReceipt(null)
            assertEquals(7, home().scope.error?.code)
            assertEquals(Message.errorHomeReceiptRequired(), home().scope.error?.message)
            assertNull(home().contentView)
        }
    }

    @Test
    fun aProductThatDoesNotExist_isToldAsSuch_andTheHomeStaysAsItWas() {
        runBlocking {
            signIn("admin")

            home().getProductsPanelScope().onOpenProduct(9_999_999L)

            assertEquals(3, home().scope.error?.code)
            assertEquals(Message.errorHomeProductNotFound(), home().scope.error?.message)
            assertNull(home().contentView)
        }
    }

    @Test
    fun whatTheHomeComplainedAbout_isGone_onceTheUserDoesSomethingElse() {
        runBlocking {
            signIn("admin")
            home().getProductsPanelScope().onOpenProduct(9_999_999L)
            assertEquals(3, home().scope.error?.code)

            home().getProductsPanelScope().onOpenProduct(DBReset.WILSON_BALL_ID)

            assertEquals(DBReset.WILSON_BALL_ID, ProductViewMock.cast(home().contentView).scope.product!!.id)
            assertNull(home().scope.error)

            home().getPurchasesPanelScope().onOpenReceipt(null)
            assertEquals(7, home().scope.error?.code)

            home().scope.onOpenCart()

            assertNull(home().scope.error)
        }
    }

    @Test
    fun someoneElsesPurchase_isAReceiptThatDoesNotExist() {
        runBlocking {
            // the id comes from the user (the address, or a view that was tampered with): admin's purchase, asked by jdoe
            signIn("jdoe")

            home().getPurchasesPanelScope().onOpenReceipt(DBReset.ADMIN_FIRST_PURCHASE_ID)

            assertEquals(5, home().scope.error?.code)
            assertEquals(Message.errorHomeReceiptNotFound(), home().scope.error?.message)
            assertNull(home().contentView, "nothing of it is shown")
        }
    }

    // :: The product

    @Test
    fun aProductScreenAlreadyOpen_showsTheProductTheAddressNamesNow_andKeepsItsOwnWhenTheAddressNamesNone() {
        runBlocking {
            signIn("admin")
            ProductKeys(app).apply { productId = DBReset.WILSON_BALL_ID }.flip()
            val screen = ProductViewMock.cast(home().contentView).scope
            assertEquals(DBReset.WILSON_BALL_ID, screen.product!!.id)

            ProductKeys(app).apply { productId = DBReset.COFFEE_MAKER_ID }.flip()

            assertSame(screen, ProductViewMock.cast(home().contentView).scope, "the same screen, reused")
            assertEquals(DBReset.COFFEE_MAKER_ID, screen.product!!.id)
            assertEquals(env.productRepo.fetchById(DBReset.COFFEE_MAKER_ID)!!.name, screen.product!!.name)

            ProductKeys(app).flip()

            assertEquals(DBReset.COFFEE_MAKER_ID, ProductViewMock.cast(home().contentView).scope.product!!.id)
        }
    }

    @Test
    fun theAddressOfAProduct_withoutAnIdItCanUse_isTheHome() {
        runBlocking {
            signIn("admin")

            ProductKeys(app).flip()
            assertNull(home().contentView)
            assertNull(home().scope.error, "an address is not a mistake of the user")

            ReceiptKeys(app).flip()
            assertNull(home().contentView)
            assertNull(home().scope.error)
        }
    }

    @Test
    fun aQuantityBelowOne_orNone_addsNothingToTheCart() {
        runBlocking {
            signIn("admin")
            home().getProductsPanelScope().onOpenProduct(DBReset.WILSON_BALL_ID)
            val screen = ProductViewMock.cast(home().contentView).scope

            screen.onAddToCart(0)

            assertEquals(2, screen.error?.code)
            assertEquals(Message.errorCartQuantityAtLeastOne(), screen.error?.message)
            assertSame(screen, ProductViewMock.cast(home().contentView).scope, "the user stays on the product")
            assertEquals(0, app.cart!!.getSize())

            screen.onAddToCart(null)

            assertEquals(3, screen.error?.code)
            assertEquals(Message.errorCartQuantityMalformed(), screen.error?.message)
            assertEquals(0, app.cart!!.getSize())
            assertEquals(0, home().scope.cartItemCount)
        }
    }

    // :: The receipt

    @Test
    fun aReceipt_showsThePurchasesDate_itsItems_andTheirTotal_andCongratulatesOnlyRightAfterBuying() {
        runBlocking {
            signIn("admin")

            home().getPurchasesPanelScope().onOpenReceipt(DBReset.ADMIN_SECOND_PURCHASE_ID)

            val screen = ReceiptViewMock.cast(home().contentView).scope
            assertFalse(screen.notifySuccess, "an old purchase, opened from the statement")
            val receipt = screen.receipt!!
            val purchase = env.purchaseRepo.fetchById(DBReset.ADMIN_SECOND_PURCHASE_ID)!!
            val items = env.purchaseItemRepo.fetch(PurchaseItemCriteria().withPurchaseId(DBReset.ADMIN_SECOND_PURCHASE_ID))
                .sortedBy { it.id }
            val day = purchase.buyDate!!.toLocalDateTime(app.timeZone).date
            assertEquals(day, receipt.date, "the day where the client is")
            assertEquals(items.map { it.id }, receipt.items.map { it.id })
            assertEquals(items.map { it.amount }, receipt.items.map { it.quantity })
            assertEquals(items.map { it.price }, receipt.items.map { it.value })
            assertEquals(
                items.map { env.productRepo.fetchById(it.productId!!)!!.name },
                receipt.items.map { it.description },
            )
            assertEquals(items.sumOf { it.price!! * it.amount!! }, receipt.total!!, 1e-9)
        }
    }

    @Test
    fun aReceiptScreenAlreadyOpen_showsThePurchaseTheAddressNamesNow() {
        runBlocking {
            signIn("admin")
            ReceiptKeys(app).apply { purchaseId = DBReset.ADMIN_FIRST_PURCHASE_ID }.flip()
            val screen = ReceiptViewMock.cast(home().contentView).scope
            assertEquals(listOf(DBReset.ADMIN_FIRST_PURCHASE_ITEM0_ID), screen.receipt!!.items.map { it.id })
            val first = screen.receipt

            ReceiptKeys(app).apply { purchaseId = DBReset.ADMIN_SECOND_PURCHASE_ID }.flip()

            assertSame(screen, ReceiptViewMock.cast(home().contentView).scope, "the same screen, reused")
            assertEquals(
                listOf(DBReset.ADMIN_SECOND_PURCHASE_ITEM0_ID, DBReset.ADMIN_SECOND_PURCHASE_ITEM1_ID),
                screen.receipt!!.items.map { it.id },
            )

            // the same purchase again is not read again
            val second = screen.receipt
            ReceiptKeys(app).apply { purchaseId = DBReset.ADMIN_SECOND_PURCHASE_ID }.flip()
            assertSame(second, screen.receipt)
            assertFalse(first === second)

            // and an address that names none keeps the one on the screen
            ReceiptKeys(app).flip()
            assertSame(second, ReceiptViewMock.cast(home().contentView).scope.receipt)
        }
    }
}
