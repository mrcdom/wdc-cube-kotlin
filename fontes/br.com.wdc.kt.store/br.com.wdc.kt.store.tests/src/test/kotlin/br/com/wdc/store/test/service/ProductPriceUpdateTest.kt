package br.com.wdc.store.test.service

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiError
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.server.LocalActionRunner
import br.com.wdc.store.api.impl.StoreApiImpls
import br.com.wdc.store.api.impl.StoreCaller
import br.com.wdc.store.api.product.ProductPriceUpdate
import br.com.wdc.store.api.product.ProductQuery
import br.com.wdc.store.api.product.ProductStructs
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * Changing a price, in process and through the codecs: only a caller holding one of [ProductPriceUpdate.ROLES] may,
 * and the role is checked before anything else, so a caller who may not learns nothing about the product.
 */
class ProductPriceUpdateTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-price")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    // the ids read at each call: the database, and on PostgreSQL its ids, are made again before each test
    private fun runnerOf(vararg roles: String, userId: () -> Long = { DBReset.ADMIN_ID }) =
        LocalActionRunner(StoreApiImpls.invoker, throughCodecs = true) { StoreCaller(userId(), roles.toSet()) }

    private val admin = runnerOf("ADMIN")
    private val manager = runnerOf("MANAGER", "CUSTOMER")
    private val customer = runnerOf("CUSTOMER") { DBReset.JOHN_DOE_ID }
    private val nobody = LocalActionRunner(StoreApiImpls.invoker, throughCodecs = true) { null }

    private fun errorOf(runner: LocalActionRunner<StoreCaller>, action: ApiAction<*>): ApiError =
        assertThrows(ApiException::class.java) { runBlocking { runner.run(action) } }.error

    private fun priceOf(productId: Long): Double =
        runBlocking { admin.run(ProductQuery(productId)).product.price }

    @Test
    fun anAdmin_changesThePrice_andGetsTheProductWithIt() = runBlocking {
        val product = admin.run(ProductPriceUpdate(DBReset.WILSON_BALL_ID, 49.90)).product
        assertEquals(DBReset.WILSON_BALL_ID, product.id)
        assertEquals(49.90, product.price, 1e-9)
        assertEquals("Wilson Ball", product.name)
        assertEquals(49.90, priceOf(DBReset.WILSON_BALL_ID), 1e-9, "the new price is the one recorded")
    }

    @Test
    fun aManager_changesThePriceToo() = runBlocking {
        manager.run(ProductPriceUpdate(DBReset.WILSON_BALL_ID, 12.0))
        assertEquals(12.0, priceOf(DBReset.WILSON_BALL_ID), 1e-9)
    }

    @Test
    fun aCustomer_isForbidden_evenForAProductThatDoesNotExist() {
        assertSame(Api.Error.FORBIDDEN, errorOf(customer, ProductPriceUpdate(DBReset.WILSON_BALL_ID, 1.0)))
        assertSame(
            Api.Error.FORBIDDEN, errorOf(customer, ProductPriceUpdate(987_654L, 1.0)),
            "the role is checked first: a caller who may not learns nothing about the product",
        )
        assertSame(
            Api.Error.FORBIDDEN, errorOf(customer, ProductPriceUpdate(DBReset.WILSON_BALL_ID, -1.0)),
            "nor whether the price would be valid",
        )
        assertEquals(45.30, priceOf(DBReset.WILSON_BALL_ID), 1e-9, "the price stays")
    }

    @Test
    fun noCaller_isTheSessionExpired() {
        assertSame(Api.Error.SESSION_EXPIRED, errorOf(nobody, ProductPriceUpdate(DBReset.WILSON_BALL_ID, 1.0)))
    }

    @Test
    fun aPriceOutOfRange_isRefused_andLeavesThePrice() {
        // NaN and the infinities cannot be written as JSON: no request carries them (the test of the valid prices covers them)
        for (price in listOf(0.0, -0.01, 1_000_000.01, 19.999)) {
            assertSame(
                ProductStructs.Error.INVALID_PRICE, errorOf(admin, ProductPriceUpdate(DBReset.WILSON_BALL_ID, price)),
                "price $price",
            )
        }
        assertEquals(45.30, priceOf(DBReset.WILSON_BALL_ID), 1e-9)
    }

    @Test
    fun aProductThatDoesNotExist_isNotFound_forAnAdmin() {
        assertSame(ProductStructs.Error.NOT_FOUND, errorOf(admin, ProductPriceUpdate(987_654L, 10.0)))
    }

    @Test
    fun theValidPrices_areMoreThanZero_atMostAMillion_inWholeCents() {
        for (price in listOf(0.01, 0.29, 19.99, 45.3, 100.0, 999_999.99, 1_000_000.0)) assertTrue(ProductPriceUpdate.isValid(price), "$price")
        // a fraction of a cent, however small, is refused: no tolerance lets it through
        for (price in listOf(0.0, 0.001, 19.995, 1.0000001, 19.990000001, 1_000_000.01, Double.NaN, Double.NEGATIVE_INFINITY)) {
            assertFalse(ProductPriceUpdate.isValid(price), "$price")
        }
    }
}
