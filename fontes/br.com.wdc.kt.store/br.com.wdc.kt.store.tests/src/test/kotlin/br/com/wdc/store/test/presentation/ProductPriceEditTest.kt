package br.com.wdc.store.test.presentation

import br.com.wdc.framework.cube.AlertSeverity
import br.com.wdc.store.domain.product.ProductRepository
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.apiErrorApiForbidden
import br.com.wdc.store.presentation.i18n.apiErrorProductInvalidPrice
import br.com.wdc.store.presentation.i18n.errorProductPriceMalformed
import br.com.wdc.store.presentation.i18n.productChangePriceQuestion
import br.com.wdc.store.presentation.presenter.open.login.LoginKeys
import br.com.wdc.store.presentation.presenter.restricted.products.ProductScope
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.mock.viewimpl.ConfirmViewMock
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
        loginView.scope.onEnter(loginView.scope.userName, userName)
        RestrictedViewMock.cast(app.getRootView()!!.contentView).getProductsPanelScope().onOpenProduct(DBReset.WILSON_BALL_ID)
        return ProductViewMock.cast(RestrictedViewMock.cast(app.getRootView()!!.contentView).contentView).scope
    }

    private suspend fun recordedPrice(): Double = ProductRepository.BEAN.get().fetchById(DBReset.WILSON_BALL_ID, null)!!.price!!

    @Test
    fun anAdmin_isOfferedTheEditor_andChangesThePrice() = runBlocking {
        val product = openTheBall("admin")
        assertTrue(product.priceEditable)

        product.dispatch(3, mapOf("p.price" to " 49.90 "))
        assertEquals(Message.productChangePriceQuestion("Wilson Ball", "$45.30", "$49.90"), app.question.message)
        assertEquals(45.30, recordedPrice(), 1e-9, "nothing is changed before the user confirms")
        app.answer(true)
        assertEquals(AlertSeverity.SUCCESS, app.closeAlert().severity)
        assertEquals(49.90, product.product!!.price, 1e-9, "the screen shows the new price")
        assertNull(product.error)
        assertEquals(49.90, recordedPrice(), 1e-9, "and it is recorded")
    }

    @Test
    fun aPriceThatIsNotANumber_orThatTheServerRefuses_saysSo() = runBlocking {
        val product = openTheBall("admin")

        product.dispatch(3, mapOf("p.price" to "twelve"))
        assertEquals(4, product.error?.code)
        assertEquals(Message.errorProductPriceMalformed(), product.error?.message)

        product.dispatch(3, mapOf("p.price" to "0"))
        app.answer(true)
        assertEquals(5, product.error?.code)
        assertEquals(Message.apiErrorProductInvalidPrice(), product.error?.message)
        assertEquals(45.30, product.product!!.price, 1e-9, "the price stays")
    }

    @Test
    fun aCustomer_isNotOffered_andIsRefusedWhenAskingAnyway() = runBlocking {
        val product = openTheBall("jdoe")
        assertFalse(product.priceEditable, "a customer is not offered the editor")

        // a client that sends the event anyway: the server checks the role
        product.dispatch(3, mapOf("p.price" to "1.00"))
        app.answer(true)
        assertEquals(5, product.error?.code)
        assertEquals(Message.apiErrorApiForbidden(), product.error?.message)
        assertFalse(product.priceEditable)
        assertEquals(45.30, product.product!!.price, 1e-9)
        assertEquals(45.30, recordedPrice(), 1e-9, "the price stays")
    }

    @Test
    fun anOfferTheServerRefuses_isNotMadeAgain() = runBlocking {
        openTheBall("jdoe")
        // the screen believes the user is an admin (roles changed without ending the session); the server does not
        app.subject!!.roles = setOf("CUSTOMER", "ADMIN")
        RestrictedViewMock.cast(app.getRootView()!!.contentView).getProductsPanelScope().onOpenProduct(DBReset.COFFEE_MAKER_ID)
        var product = ProductViewMock.cast(RestrictedViewMock.cast(app.getRootView()!!.contentView).contentView).scope
        assertTrue(product.priceEditable)

        product.dispatch(3, mapOf("p.price" to "1.00"))
        app.answer(true)
        assertEquals(Message.apiErrorApiForbidden(), product.error?.message)
        assertFalse(product.priceEditable)
        assertEquals(setOf("CUSTOMER"), app.subject!!.roles, "the roles the server refused are forgotten")

        RestrictedViewMock.cast(app.getRootView()!!.contentView).getProductsPanelScope().onOpenProduct(DBReset.WILSON_BALL_ID)
        product = ProductViewMock.cast(RestrictedViewMock.cast(app.getRootView()!!.contentView).contentView).scope
        assertFalse(product.priceEditable, "another product does not offer it again")
    }

    @Test
    fun aPriceTheUserDoesNotConfirm_isNotChanged() = runBlocking {
        val product = openTheBall("admin")

        product.dispatch(3, mapOf("p.price" to "49.90"))
        app.answer(false)

        assertNull(app.rootScope.dialog)
        assertEquals(45.30, product.product!!.price, 1e-9)
        assertEquals(45.30, recordedPrice(), 1e-9)
    }

    @Test
    fun aPriceAskedAbout_goesAwayWhenTheUserGoesToAnotherProduct() = runBlocking {
        val product = openTheBall("admin")
        product.dispatch(3, mapOf("p.price" to "49.90"))
        assertTrue(app.viewOf(app.question) is ConfirmViewMock)

        RestrictedViewMock.cast(app.getRootView()!!.contentView).getProductsPanelScope().onOpenProduct(DBReset.COFFEE_MAKER_ID)

        assertNull(app.rootScope.dialog, "the question went away with the screen")
        assertEquals(45.30, recordedPrice(), 1e-9)
    }

    @Test
    fun aNumberThatIsNotFinite_isMalformed() = runBlocking {
        val product = openTheBall("admin")
        for (typed in listOf("NaN", "Infinity", "1e400")) {
            product.dispatch(3, mapOf("p.price" to typed))
            assertEquals(Message.errorProductPriceMalformed(), product.error?.message, typed)
        }
        assertEquals(45.30, product.product!!.price, 1e-9)
    }

    @Test
    fun aPriceWithNoBreakSpacesAround_isReadAsThePrice() = runBlocking {
        val product = openTheBall("admin")
        // U+00A0 and U+202F, as a number copied from a formatted page may carry them
        product.dispatch(3, mapOf("p.price" to "\u00A049.90\u202F"))
        assertEquals(Message.productChangePriceQuestion("Wilson Ball", "$45.30", "$49.90"), app.question.message)
        app.answer(false)
        assertEquals(45.30, recordedPrice(), 1e-9)
    }
}
