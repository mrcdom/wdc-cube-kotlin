package br.com.wdc.store.presentation.presenter.restricted.products

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.FormParam
import br.com.wdc.framework.cube.ScopeSlot
import br.com.wdc.store.domain.exception.OfflineException
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.errorCartNotAvailable
import br.com.wdc.store.presentation.i18n.errorInvalidQuantityFormat
import br.com.wdc.store.presentation.i18n.errorQuantityAtLeastOne
import br.com.wdc.store.presentation.presenter.RootPresenter
import br.com.wdc.store.presentation.presenter.restricted.cart.CartKeys
import br.com.wdc.store.presentation.presenter.restricted.home.HomeKeys
import br.com.wdc.store.presentation.presenter.restricted.products.calls.ProductQuery

class ProductPresenter(app: RootPresenter) : AbstractCubePresenter<RootPresenter>(app) {

    companion object {
        private val LOG = Log.getLogger("ProductPresenter")
    }

    // :: Public Instance Fields

    val scope = bind(ProductScope())

    // :: Internal Instance Fields

    private var ownerSlot: ScopeSlot? = null

    init {
        scope.onOpenProducts = action(1) { onOpenProducts() }
        scope.onAddToCart = actionOf(2, FormParam.int("p.quantity")) { onAddToCart(it) }
    }

    // :: Cube API

    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
        val keys = ProductKeys(app, intent)
        val oldProductId = scope.product?.id

        val newProductId = keys.productId ?: oldProductId ?: run {
            // no usable id in the address: nothing to show; go to the home, with the intent in transit
            HomeKeys(app, intent).flip()
            return false
        }

        if (scope.product == null || newProductId != oldProductId) {
            scope.product = ProductQuery(productId = newProductId).run()
        }

        // read on every call: a reused presenter goes where its parent puts it now, not where it was first put
        ownerSlot = keys.parentSlot
        if (initialization) {
            scope.errorCode = 0
            scope.errorMessage = null
            if (scope.product == null) {
                throw AssertionError("Missing Product")
            }

        }

        ownerSlot?.setScope(scope)

        return true
    }

    override fun publishParameters(intent: CubeIntent) {
        ProductKeys(app, intent).productId = scope.product?.id
    }

    // :: User Actions

    private suspend fun onOpenProducts() {
        HomeKeys(app).flip()
    }

    private suspend fun onAddToCart(quantity: Int?) {
        if (quantity == null) {
            errorInvalidQuantity()
            LOG.warn("onAddToCart.errorInvalidQuantity: {}", scope.errorMessage)
            return
        }

        if (quantity < 1) {
            alertCartItemWidthLessThanOneItem()
            LOG.warn("onAddToCart.alertCartItemWidthLessThanOneItem: {}", scope.errorMessage)
            return
        }

        try {
            val kept = app.cart!!.addProduct(scope.product!!, quantity)

            // adding leaves this screen for the cart: told here, a quantity that was limited would not be seen. The
            // cart tells it, next to the row with what was kept
            CartKeys(app).apply { quantityLimited = kept.limited }.flip()
        } catch (caught: OfflineException) {
            alertDatabaseNotAvailable()
            LOG.error(scope.errorMessage.toString(), caught)
        }
    }

    // :: Messages

    private fun alertDatabaseNotAvailable() {
        scope.errorCode = 1
        scope.errorMessage = Message.errorCartNotAvailable()
    }

    private fun alertCartItemWidthLessThanOneItem() {
        scope.errorCode = 2
        scope.errorMessage = Message.errorQuantityAtLeastOne()
    }

    private fun errorInvalidQuantity() {
        scope.errorCode = 3
        scope.errorMessage = Message.errorInvalidQuantityFormat()
    }
}
