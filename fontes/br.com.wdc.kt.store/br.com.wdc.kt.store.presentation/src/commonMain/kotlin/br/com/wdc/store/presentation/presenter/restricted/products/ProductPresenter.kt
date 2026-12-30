package br.com.wdc.store.presentation.presenter.restricted.products

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.AlertSeverity
import br.com.wdc.framework.cube.ChosenFile
import br.com.wdc.framework.cube.ClientFileException
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.ScopeError
import br.com.wdc.store.api.product.ProductImageUpdate
import br.com.wdc.store.api.product.ProductPriceUpdate
import br.com.wdc.store.api.product.ProductQuery
import br.com.wdc.store.api.product.ProductStructs
import br.com.wdc.store.presentation.StoreApplication
import br.com.wdc.store.presentation.exception.ProductNotFoundException
import br.com.wdc.store.presentation.i18n.ApiErrorMessages
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.errorCartQuantityAtLeastOne
import br.com.wdc.store.presentation.i18n.errorCartQuantityMalformed
import br.com.wdc.store.presentation.i18n.errorProductImageInvalid
import br.com.wdc.store.presentation.i18n.errorProductPriceMalformed
import br.com.wdc.store.presentation.i18n.productChangePriceQuestion
import br.com.wdc.store.presentation.i18n.productImageChanged
import br.com.wdc.store.presentation.i18n.productImageChecking
import br.com.wdc.store.presentation.i18n.productImageReading
import br.com.wdc.store.presentation.i18n.productImageSaving
import br.com.wdc.store.presentation.i18n.productPriceChanged
import br.com.wdc.store.presentation.presenter.restricted.cart.CartKeys
import br.com.wdc.store.presentation.presenter.restricted.home.HomeKeys
import br.com.wdc.store.presentation.presenter.restricted.products.structs.ProductInfo
import br.com.wdc.store.presentation.util.priceText

class ProductPresenter(app: StoreApplication) : AbstractCubePresenter<StoreApplication, ProductScope>(app, ProductScope()) {

    companion object {
        private val LOG = Log.getLogger("ProductPresenter")
    }

    // :: Public Instance Fields


    // :: Internal Instance Fields

    /**
     * The image being sent: read from the client and saved off the turn of the actions, its steps and its answer
     * applied in turns of their own. `null` when a later start made it stale.
     */
    private val imageUpload = delivery<ProductImageUpdate?>(failed = { imageRefused(it) }) { imageReplaced(it) }
        .reporting<Message> { step -> scope.imageProgress = step }

    init {
        scope.onOpenProducts.bind { onOpenProducts() }
        scope.onAddToCart.bind { onAddToCart(it) }
        scope.onChangePrice.bind { onChangePrice(it) }
        scope.onChangeImage.bind { onChangeImage(it) }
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
            scope.product = loadProduct(newProductId)
        }

        if (initialization) {
            scope.error = null
            if (scope.product == null) {
                throw AssertionError("Missing Product")
            }
        }
        // read on every call too: what the user may do is what the session says now
        scope.priceEditable = app.subject?.holdsAny(ProductPriceUpdate.ROLES) == true
        scope.imageEditable = app.subject?.holdsAny(ProductImageUpdate.ROLES) == true

        // read on every call: a reused presenter goes where its parent puts it now, not where it was first put
        keys.showInParent(scope)

        return true
    }

    override fun publishParameters(intent: CubeIntent) {
        ProductKeys(app, intent).productId = scope.product?.id
    }

    /** The product with its description; one that does not exist fails the navigation ([ProductNotFoundException]). */
    private suspend fun loadProduct(productId: Long): ProductInfo {
        val product = try {
            app.actions.run(ProductQuery(productId)).product
        } catch (caught: ApiException) {
            if (caught.error == ProductStructs.Error.NOT_FOUND) throw ProductNotFoundException()
            throw caught
        }
        return ProductInfo.of(product)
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

        val kept = app.cart!!.addProduct(scope.product!!, quantity)

        // adding leaves this screen for the cart: told here, a quantity that was limited would not be seen. The cart
        // tells it, next to the row with what was kept
        CartKeys(app).apply { quantityLimited = kept.limited }.flip()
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

    /**
     * The price the user confirmed: written, and the user told so. Only a user holding one of
     * [ProductPriceUpdate.ROLES] may: anyone else is refused with `api.FORBIDDEN`. Every refusal is said by the text of
     * its code, as the toast says it.
     */
    private suspend fun changePrice(productId: Long, price: Double) {
        try {
            val changed = ProductInfo.of(app.actions.run(ProductPriceUpdate(productId, price)).product)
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
                ProductStructs.Error.INVALID_PRICE, ProductStructs.Error.NOT_FOUND -> errorPriceRefused(ApiErrorMessages.of(caught))
                Api.Error.UNAVAILABLE -> {
                    errorPriceRefused(ApiErrorMessages.of(caught))
                    LOG.error("onChangePrice.errorPriceRefused: the database is offline", caught)
                    return
                }
                else -> throw caught
            }
            LOG.warn("onChangePrice.errorPriceRefused: {}", caught.error.code)
        }
    }

    /**
     * Replaces the product's image with the file the user chose. What the client says of it (its size, its type) only
     * spares a read that would be refused: the bytes are read up to the largest image, and the server judges them.
     */
    private fun onChangeImage(file: ChosenFile) {
        val product = scope.product ?: return
        // not the server's rule, which judges the bytes: the user is told at once, without reading and sending a file
        // that would be refused
        if (file.size > ProductImageUpdate.MAX_IMAGE || !(file.isOfType("image/png") || file.isOfType("image/jpeg"))) {
            errorImageInvalid()
            LOG.warn("onChangeImage.errorImageInvalid: {} ({}, {} bytes)", file.name, file.type, file.size)
            return
        }
        scope.error = null
        val productId = product.id
        val read = app.clientFile(file, ProductImageUpdate.MAX_IMAGE.toLong())
        imageUpload.start { progress ->
            progress.report(Message.productImageReading())
            val image = read()
            if (!progress.wanted) return@start null
            val update = ProductImageUpdate(productId, image)
            // the server's steps come as the presenter's own
            app.actions.run(update, progress.from(::messageOf))
            update
        }
    }

    /** What the screen says of a step the server reached. */
    private fun messageOf(step: ProductImageUpdate.Step): Message = when (step) {
        ProductImageUpdate.Step.CHECKING -> Message.productImageChecking()
        ProductImageUpdate.Step.SAVING -> Message.productImageSaving()
    }

    /** The image was saved: says so, if that product is still on screen. */
    private suspend fun imageReplaced(update: ProductImageUpdate?) {
        scope.imageProgress = null
        val shown = scope.product ?: return
        if (update == null || shown.id != update.productId) return
        scope.imageVersion++
        app.dialogs.alert(this, AlertSeverity.SUCCESS, Message.productImageChanged(product = shown.name.orEmpty()))
    }

    private fun imageRefused(failure: Exception) {
        scope.imageProgress = null
        if (failure is ClientFileException) {
            errorImageInvalid()
            LOG.warn("imageRefused.errorImageInvalid: {}", failure.message)
            return
        }
        if (failure !is ApiException) throw failure
        when (failure.error) {
            // the server says the user does not hold the role: the screen stops offering it
            Api.Error.FORBIDDEN -> scope.imageEditable = false
            ProductStructs.Error.INVALID_IMAGE, ProductStructs.Error.NOT_FOUND, Api.Error.UNAVAILABLE -> {}
            else -> throw failure
        }
        scope.error = ScopeError(7, ApiErrorMessages.of(failure))
        LOG.warn("imageRefused: {}", failure.error.code)
    }

    /** The price the user typed; `null` when it is not a number, or not a finite one ("NaN", "Infinity", "1e400"). */
    private fun priceOf(typed: String?): Double? =
        typed?.trim()?.takeIf { it.isNotEmpty() }?.toDoubleOrNull()?.takeIf { it.isFinite() }

    // :: Messages

    private fun alertCartItemWidthLessThanOneItem() {
        scope.error = ScopeError(2, Message.errorCartQuantityAtLeastOne())
    }

    private fun errorPriceMalformed() {
        scope.error = ScopeError(4, Message.errorProductPriceMalformed())
    }

    private fun errorImageInvalid() {
        scope.error = ScopeError(6, Message.errorProductImageInvalid())
    }

    private fun errorPriceRefused(message: Message) {
        scope.error = ScopeError(5, message)
    }

    private fun errorInvalidQuantity() {
        scope.error = ScopeError(3, Message.errorCartQuantityMalformed())
    }
}
