package br.com.wdc.store.test.presentation

import br.com.wdc.framework.cube.UndoProbe
import br.com.wdc.store.presentation.presenter.open.login.LoginKeys
import br.com.wdc.store.presentation.presenter.restricted.cart.CartKeys
import br.com.wdc.store.presentation.presenter.restricted.home.HomeKeys
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.mock.viewimpl.LoginViewMock
import br.com.wdc.store.test.mock.viewimpl.ProductViewMock
import br.com.wdc.store.test.mock.viewimpl.RestrictedViewMock
import br.com.wdc.store.test.util.BasePresentationTest
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Every navigation of the Store could be undone exactly (ADR 0042): with an undo probe installed, each navigation of a
 * whole visit — sign in, a product, the cart, back home, another product — is first tried, failed at its last moment
 * and undone, and what the presenters hold must come back as it was.
 */
class StoreUndoProbeTest : BasePresentationTest() {

    @Test
    fun everyNavigationOfAVisit_comesBackExactly() = runBlocking {
        val probe = UndoProbe.install(app)

        LoginKeys(app).flip()
        val root = app.getRootView()!!
        val login = LoginViewMock.cast(root.contentView)
        login.scope.userName = "admin"
        login.scope.password = "admin"
        login.scope.onEnter()

        RestrictedViewMock.cast(root.contentView).getProductsPanelScope().onOpenProduct(DBReset.FLASH_DRIVE_2GB_ID)
        ProductViewMock.cast(RestrictedViewMock.cast(root.contentView).contentView).scope.onAddToCart(1)
        HomeKeys(app).flip()
        RestrictedViewMock.cast(root.contentView).getProductsPanelScope().onOpenProduct(DBReset.WILSON_BALL_ID)
        CartKeys(app).flip()
        HomeKeys(app).flip()

        assertTrue(probe.navigationsProbed >= 7, "navigations tried: ${probe.navigationsProbed}")
        assertEquals(emptyList<String>(), probe.differences, probe.differences.joinToString("\n"))
    }
}
