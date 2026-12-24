package br.com.wdc.store.test

import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.CubePresenter
import br.com.wdc.framework.cube.AbstractPresenter
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.ScopeSlot
import br.com.wdc.store.presentation.presenter.RootKeys
import br.com.wdc.store.presentation.presenter.open.login.LoginKeys
import br.com.wdc.store.presentation.presenter.restricted.cart.CartKeys
import br.com.wdc.store.presentation.presenter.restricted.products.ProductKeys
import br.com.wdc.store.presentation.presenter.restricted.receipt.ReceiptKeys
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.mock.viewimpl.CartViewMock
import br.com.wdc.store.test.mock.viewimpl.LoginViewMock
import br.com.wdc.store.test.mock.viewimpl.ProductViewMock
import br.com.wdc.store.test.mock.viewimpl.ReceiptViewMock
import br.com.wdc.store.test.mock.viewimpl.RestrictedViewMock
import br.com.wdc.store.test.util.BasePresentationTest
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/**
 * A reused presenter puts its view in the slot its parent offers **now**, not in the one it got when it was
 * created: the navigation reuses a presenter by place, and the parent offers the slot again on every navigation —
 * it may offer another one (a business rule, another parent, a redirect or a rollback that re-applies the route).
 */
class OwnerSlotTest : BasePresentationTest() {

    /** The live presenter whose bound scope is [scope]. */
    private fun presenterOf(scope: Scope): CubePresenter {
        var found: CubePresenter? = null
        app.forEachPresenter { if (it.scope === scope) found = it }
        return found ?: error("no presenter for ${scope::class.simpleName}")
    }

    /** Re-applies the presenter of [scope] as a reused one (`initialization = false`) with a new owner slot. */
    private suspend fun reapplyWithANewSlot(scope: Scope, configure: (CubeIntent) -> Unit = {}): Scope? {
        var placed: Scope? = null
        val intent = app.newIntent()
        configure(intent)
        RootKeys(app, intent).parentSlot = ScopeSlot { placed = it }
        presenterOf(scope).applyParameters(intent, false, true)
        return placed
    }

    /** Re-applies the presenter of [scope] as a reused one, offering it no slot: the error it fails with. */
    private suspend fun reapplyWithoutASlot(scope: Scope, configure: (CubeIntent) -> Unit = {}): String {
        val intent = app.newIntent()
        configure(intent)
        try {
            presenterOf(scope).applyParameters(intent, false, true)
        } catch (e: IllegalStateException) {
            return e.message ?: ""
        }
        fail<Unit>("${scope::class.simpleName}: accepted a navigation that offered no slot")
        return ""
    }

    private suspend fun gotoRestricted(): RestrictedViewMock {
        LoginKeys(app).flip()
        val loginView = LoginViewMock.cast(app.getRootView()!!.contentView)
        loginView.scope.userName = "admin"
        loginView.scope.onEnter(loginView.scope.userName, "admin")
        return RestrictedViewMock.cast(app.getRootView()!!.contentView)
    }

    @Test
    fun login_followsTheSlotOfferedNow() = runBlocking {
        LoginKeys(app).flip()
        val loginView = LoginViewMock.cast(app.getRootView()!!.contentView)
        assertSame(loginView.scope, reapplyWithANewSlot(loginView.scope))
    }

    @Test
    fun home_followsTheSlotOfferedNow() = runBlocking {
        val home = gotoRestricted()
        assertSame(home.scope, reapplyWithANewSlot(home.scope))
    }

    @Test
    fun product_followsTheSlotOfferedNow() = runBlocking {
        val home = gotoRestricted()
        home.getProductsPanelScope().onOpenProduct(DBReset.FLASH_DRIVE_2GB_ID)
        val productView = ProductViewMock.cast(RestrictedViewMock.cast(app.getRootView()!!.contentView).contentView)
        val placed = reapplyWithANewSlot(productView.scope) { ProductKeys(app, it).productId = DBReset.FLASH_DRIVE_2GB_ID }
        assertSame(productView.scope, placed)
    }

    @Test
    fun cart_followsTheSlotOfferedNow() = runBlocking {
        gotoRestricted()
        CartKeys(app).flip()
        val cartView = CartViewMock.cast(RestrictedViewMock.cast(app.getRootView()!!.contentView).contentView)
        assertSame(cartView.scope, reapplyWithANewSlot(cartView.scope))
    }

    @Test
    fun receipt_followsTheSlotOfferedNow() = runBlocking {
        val home = gotoRestricted()
        home.getPurchasesPanelScope().onOpenReceipt(DBReset.ADMIN_SECOND_PURCHASE_ID)
        val receiptView = ReceiptViewMock.cast(RestrictedViewMock.cast(app.getRootView()!!.contentView).contentView)
        val placed = reapplyWithANewSlot(receiptView.scope) { ReceiptKeys(app, it).purchaseId = DBReset.ADMIN_SECOND_PURCHASE_ID }
        assertSame(receiptView.scope, placed)
    }

    @Test
    fun aNavigationThatOffersNoSlot_failsNamingThePlace() = runBlocking {
        LoginKeys(app).flip()
        val loginView = LoginViewMock.cast(app.getRootView()!!.contentView)
        assertEquals("login: no slot was offered by its parent", reapplyWithoutASlot(loginView.scope))

        val home = gotoRestricted()
        assertEquals("home: no slot was offered by its parent", reapplyWithoutASlot(home.scope))

        home.getProductsPanelScope().onOpenProduct(DBReset.FLASH_DRIVE_2GB_ID)
        val productView = ProductViewMock.cast(RestrictedViewMock.cast(app.getRootView()!!.contentView).contentView)
        assertEquals("product: no slot was offered by its parent", reapplyWithoutASlot(productView.scope) { ProductKeys(app, it).productId = DBReset.FLASH_DRIVE_2GB_ID })

        CartKeys(app).flip()
        val cartView = CartViewMock.cast(RestrictedViewMock.cast(app.getRootView()!!.contentView).contentView)
        assertEquals("cart: no slot was offered by its parent", reapplyWithoutASlot(cartView.scope))

        RestrictedViewMock.cast(app.getRootView()!!.contentView).getPurchasesPanelScope()
            .onOpenReceipt(DBReset.ADMIN_SECOND_PURCHASE_ID)
        val receiptView = ReceiptViewMock.cast(RestrictedViewMock.cast(app.getRootView()!!.contentView).contentView)
        assertEquals("receipt: no slot was offered by its parent", reapplyWithoutASlot(receiptView.scope) { ReceiptKeys(app, it).purchaseId = DBReset.ADMIN_SECOND_PURCHASE_ID })
    }
}
