package br.com.wdc.store.test.presentation

import br.com.wdc.store.domain.product.ProductRepository
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.errorProductPriceForbidden
import br.com.wdc.store.presentation.i18n.errorProductPriceInvalid
import br.com.wdc.store.presentation.i18n.errorProductPriceMalformed
import br.com.wdc.store.presentation.presenter.open.login.LoginKeys
import br.com.wdc.store.presentation.presenter.restricted.products.ProductScope
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.mock.viewimpl.LoginViewMock
import br.com.wdc.store.test.mock.viewimpl.ProductViewMock
import br.com.wdc.store.test.mock.viewimpl.RestrictedViewMock
import br.com.wdc.store.test.util.BasePresentationTest
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The product screen offers the price editor only to a user who may change prices, and a client that asks anyway is
 * refused by the server: the screen says so, and the price stays.
 */
class ProductPriceEditTest : BasePresentationTest() {

    private suspend fun openTheBall(userName: String): ProductScope {
        LoginKeys(app).flip()
        val loginView = LoginViewMock.cast(app.getRootView()!!.contentView)
        loginView.scope.userName = userName
        loginView.scope.password = userName
        loginView.scope.onEnter()
        RestrictedViewMock.cast(app.getRootView()!!.contentView).getProductsPanelScope().onOpenProduct(DBReset.WILSON_BALL_ID)
        return ProductViewMock.cast(RestrictedViewMock.cast(app.getRootView()!!.contentView).contentView).scope
    }

    private suspend fun recordedPrice(): Double = ProductRepository.BEAN.get().fetchById(DBReset.WILSON_BALL_ID, null)!!.price!!

    @Test
    fun anAdmin_isOfferedTheEditor_andChangesThePrice() = runBlocking {
        val product = openTheBall("admin")
        assertTrue(product.priceEditable)

        product.dispatch(3, mapOf("p.price" to " 49.90 "))
        assertEquals(49.90, product.product!!.price, 1e-9, "the screen shows the new price")
        assertEquals(0, product.errorCode)
        assertNull(product.errorMessage)
        assertEquals(49.90, recordedPrice(), 1e-9, "and it is recorded")
    }

    @Test
    fun aPriceThatIsNotANumber_orThatTheServerRefuses_saysSo() = runBlocking {
        val product = openTheBall("admin")

        product.dispatch(3, mapOf("p.price" to "twelve"))
        assertEquals(4, product.errorCode)
        assertEquals(Message.errorProductPriceMalformed(), product.errorMessage)

        product.dispatch(3, mapOf("p.price" to "0"))
        assertEquals(5, product.errorCode)
        assertEquals(Message.errorProductPriceInvalid(), product.errorMessage)
        assertEquals(45.30, product.product!!.price, 1e-9, "the price stays")
    }

    @Test
    fun aCustomer_isNotOffered_andIsRefusedWhenAskingAnyway() = runBlocking {
        val product = openTheBall("fulano")
        assertFalse(product.priceEditable, "a customer is not offered the editor")

        // a client that sends the event anyway: the server checks the role
        product.dispatch(3, mapOf("p.price" to "1.00"))
        assertEquals(5, product.errorCode)
        assertEquals(Message.errorProductPriceForbidden(), product.errorMessage)
        assertFalse(product.priceEditable)
        assertEquals(45.30, product.product!!.price, 1e-9)
        assertEquals(45.30, recordedPrice(), 1e-9, "the price stays")
    }

    @Test
    fun anOfferTheServerRefuses_isNotMadeAgain() = runBlocking {
        openTheBall("fulano")
        // the screen believes the user is an admin (roles changed without ending the session); the server does not
        app.subject!!.roles = setOf("CUSTOMER", "ADMIN")
        RestrictedViewMock.cast(app.getRootView()!!.contentView).getProductsPanelScope().onOpenProduct(DBReset.COFFEE_MAKER_ID)
        var product = ProductViewMock.cast(RestrictedViewMock.cast(app.getRootView()!!.contentView).contentView).scope
        assertTrue(product.priceEditable)

        product.dispatch(3, mapOf("p.price" to "1.00"))
        assertEquals(Message.errorProductPriceForbidden(), product.errorMessage)
        assertFalse(product.priceEditable)
        assertEquals(setOf("CUSTOMER"), app.subject!!.roles, "the roles the server refused are forgotten")

        RestrictedViewMock.cast(app.getRootView()!!.contentView).getProductsPanelScope().onOpenProduct(DBReset.WILSON_BALL_ID)
        product = ProductViewMock.cast(RestrictedViewMock.cast(app.getRootView()!!.contentView).contentView).scope
        assertFalse(product.priceEditable, "another product does not offer it again")
    }

    @Test
    fun aNumberThatIsNotFinite_isMalformed() = runBlocking {
        val product = openTheBall("admin")
        for (typed in listOf("NaN", "Infinity", "1e400")) {
            product.dispatch(3, mapOf("p.price" to typed))
            assertEquals(Message.errorProductPriceMalformed(), product.errorMessage, typed)
        }
        assertEquals(45.30, product.product!!.price, 1e-9)
    }
}
