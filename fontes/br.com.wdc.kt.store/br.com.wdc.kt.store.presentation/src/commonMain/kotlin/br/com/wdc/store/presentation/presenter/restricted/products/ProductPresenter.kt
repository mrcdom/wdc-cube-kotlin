package br.com.wdc.store.presentation.presenter.restricted.products

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.AlertSeverity
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.ScopeError
import br.com.wdc.framework.cube.ScopeSlot
import br.com.wdc.store.api.product.ProductPriceUpdate
import br.com.wdc.store.api.product.ProductStructs
import br.com.wdc.store.domain.exception.OfflineException
import br.com.wdc.store.presentation.StoreApplication
import br.com.wdc.store.presentation.exception.ProductNotFoundException
import br.com.wdc.store.presentation.i18n.ApiErrorMessages
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.errorCartUnavailable
import br.com.wdc.store.presentation.i18n.errorCartQuantityMalformed
import br.com.wdc.store.presentation.i18n.errorProductPriceMalformed
import br.com.wdc.store.presentation.i18n.errorCartQuantityAtLeastOne
import br.com.wdc.store.presentation.i18n.productChangePriceQuestion
import br.com.wdc.store.presentation.i18n.productPriceChanged
import br.com.wdc.store.presentation.presenter.changePrice
import br.com.wdc.store.presentation.presenter.fetchProduct
import br.com.wdc.store.presentation.presenter.restricted.cart.CartKeys
import br.com.wdc.store.presentation.presenter.restricted.home.HomeKeys
import br.com.wdc.store.presentation.util.priceText

class ProductPresenter(app: StoreApplication) : AbstractCubePresenter<StoreApplication, ProductScope>(app, ProductScope()) {

    companion object {
        private val LOG = Log.getLogger("ProductPresenter")
    }

    // :: Public Instance Fields


    // :: Internal Instance Fields

    private var ownerSlot: ScopeSlot? = null

    init {
        scope.onOpenProducts.bind { onOpenProducts() }
        scope.onAddToCart.bind { onAddToCart(it) }
        scope.onChangePrice.bind { onChangePrice(it) }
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
            scope.product = app.fetchProduct(newProductId)
        }

        // read on every call: a reused presenter goes where its parent puts it now, not where it was first put
        ownerSlot = keys.parentSlot
        if (initialization) {
            scope.error = null
            if (scope.product == null) {
                throw AssertionError("Missing Product")
            }
        }
        // read on every call too: what the user may do is what the session says now
        scope.priceEditable = app.subject?.holdsAny(ProductPriceUpdate.ROLES) == true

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
            LOG.warn("onAddToCart.errorInvalidQuantity: {}", scope.error?.message)
            return
        }

        if (quantity < 1) {
            alertCartItemWidthLessThanOneItem()
            LOG.warn("onAddToCart.alertCartItemWidthLessThanOneItem: {}", scope.error?.message)
            return
        }

        try {
            val kept = app.cart!!.addProduct(scope.product!!, quantity)

            // adding leaves this screen for the cart: told here, a quantity that was limited would not be seen. The
            // cart tells it, next to the row with what was kept
            CartKeys(app).apply { quantityLimited = kept.limited }.flip()
        } catch (caught: OfflineException) {
            alertDatabaseNotAvailable()
            LOG.error(scope.error?.message.toString(), caught)
        }
    }

    private suspend fun onChangePrice(typed: String?) {
        val price = priceOf(typed)
        if (price == null) {
            errorPriceMalformed()
            LOG.warn("onChangePrice.errorPriceMalformed: {}", typed)
            return
        }

        // what the last try complained about is over: the user asks again
        scope.error = null
        val product = scope.product!!
        val question = Message.productChangePriceQuestion(
            product = product.name.orEmpty(),
            from = priceText(product.price),
            to = priceText(price),
        )
        // the product on screen when the answer comes is still the one asked about
        app.dialogs.confirm(this, question) { yes -> if (yes && scope.product?.id == product.id) changePrice(product.id, price) }
    }

    /** The price the user confirmed: written, and the user told so. */
    private suspend fun changePrice(productId: Long, price: Double) {
        try {
            val changed = app.changePrice(productId, price)
            scope.product = changed
            scope.error = null
            val told = Message.productPriceChanged(product = changed.name.orEmpty(), price = priceText(changed.price))
            app.dialogs.alert(this, AlertSeverity.SUCCESS, told)
        } catch (caught: ApiException) {
            when (caught.error) {
                Api.Error.FORBIDDEN -> {
                    // the server says the user does not hold the role (a client that was not offered it, or roles
                    // changed without ending the session): the screen stops offering it
                    scope.priceEditable = false
                    app.subject?.let { it.roles = it.roles - ProductPriceUpdate.ROLES }
                    errorPriceRefused(ApiErrorMessages.of(caught))
                }
                ProductStructs.Error.INVALID_PRICE -> errorPriceRefused(ApiErrorMessages.of(caught))
                else -> throw caught
            }
            LOG.warn("onChangePrice.errorPriceRefused: {}", caught.error.code)
        } catch (_: ProductNotFoundException) {
            // every refusal is said by the text of its code, as the toast says it
            errorPriceRefused(ApiErrorMessages.of(ApiException(ProductStructs.Error.NOT_FOUND)))
            LOG.warn("onChangePrice.errorPriceRefused: product {} not found", scope.product?.id)
        } catch (caught: OfflineException) {
            errorPriceRefused(ApiErrorMessages.of(ApiException(Api.Error.UNAVAILABLE)))
            LOG.error("onChangePrice.errorPriceRefused: the database is offline", caught)
        }
    }

    /** The price the user typed; `null` when it is not a number, or not a finite one ("NaN", "Infinity", "1e400"). */
    private fun priceOf(typed: String?): Double? =
        typed?.trim()?.takeIf { it.isNotEmpty() }?.toDoubleOrNull()?.takeIf { it.isFinite() }

    // :: Messages

    private fun alertDatabaseNotAvailable() {
        scope.error = ScopeError(1, Message.errorCartUnavailable())
    }

    private fun alertCartItemWidthLessThanOneItem() {
        scope.error = ScopeError(2, Message.errorCartQuantityAtLeastOne())
    }

    private fun errorPriceMalformed() {
        scope.error = ScopeError(4, Message.errorProductPriceMalformed())
    }

    private fun errorPriceRefused(message: Message) {
        scope.error = ScopeError(5, message)
    }

    private fun errorInvalidQuantity() {
        scope.error = ScopeError(3, Message.errorCartQuantityMalformed())
    }
}
