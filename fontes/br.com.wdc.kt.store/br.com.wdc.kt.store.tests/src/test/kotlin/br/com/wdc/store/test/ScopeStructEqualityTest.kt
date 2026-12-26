package br.com.wdc.store.test

import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.Scope
import br.com.wdc.store.api.product.ProductStructs.ProductItem
import br.com.wdc.store.presentation.presenter.restricted.home.ProductsPanelScope
import br.com.wdc.store.presentation.presenter.restricted.products.structs.ProductInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame

/**
 * The structures the scopes carry are equal by value (`ViewContractTest` checks each one): a field compares a new value
 * with the one it holds, so a list of equal items loaded again is no change, and a remote client does not get it again.
 */
class ScopeStructEqualityTest {

    init {
        JsonOutputFactory.installCommon()
    }

    @Test
    fun aListOfEqualProducts_loadedAgain_isNoChange() {
        val panel = ProductsPanelScope()
        panel.products = listOf(ProductInfo.of(product(12.5)))
        val since = Scope.stamp()

        val again = listOf(ProductInfo.of(product(12.5)))
        assertNotSame(panel.products!![0], again[0])
        panel.products = again

        assertEquals(null, panel.write("p:1", output(), since, null), "not stamped again: nothing to send")
    }

    @Test
    fun aProductWhosePriceChanged_isAChange() {
        val panel = ProductsPanelScope()
        panel.products = listOf(ProductInfo.of(product(12.5)))
        val since = Scope.stamp()

        panel.products = listOf(ProductInfo.of(product(99.0)))

        assertEquals(setOf("products"), panel.write("p:1", output(), since, null)?.fields)
    }

    private fun output() = JsonOutputFactory.createStringOutput().output

    private fun product(price: Double) = ProductItem(id = 7, name = "Mug", price = price, description = "A mug")
}
