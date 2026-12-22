package br.com.wdc.store.presentation.presenter.restricted.cart

import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.function.Registration
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.AlertSeverity
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.ScopeError
import br.com.wdc.framework.cube.ScopeSlot
import br.com.wdc.store.domain.exception.InvalidCartItemException
import br.com.wdc.store.domain.exception.OfflineException
import br.com.wdc.store.presentation.StoreApplication
import br.com.wdc.store.presentation.exception.ProductNotFoundException
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.cartRemoveQuestion
import br.com.wdc.store.presentation.i18n.errorCartPricesChanged
import br.com.wdc.store.presentation.i18n.errorDatabaseOffline
import br.com.wdc.store.presentation.i18n.errorCartEmptyPurchase
import br.com.wdc.store.presentation.i18n.errorCartQuantityBelowOne
import br.com.wdc.store.presentation.i18n.errorCartProductMalformed
import br.com.wdc.store.presentation.i18n.errorCartQuantityMalformed
import br.com.wdc.store.presentation.i18n.errorCartProductNotFound
import br.com.wdc.store.presentation.i18n.errorCartQuantityAboveMaximum
import br.com.wdc.store.presentation.presenter.fetchPrices
import br.com.wdc.store.presentation.presenter.restricted.home.HomeKeys
import br.com.wdc.store.presentation.presenter.restricted.receipt.ReceiptKeys
import kotlin.math.roundToLong
import kotlin.time.Duration.Companion.seconds

class CartPresenter(app: StoreApplication) : AbstractCubePresenter<StoreApplication, CartScope>(app, CartScope()) {

    companion object {
        private val LOG = Log.getLogger("CartPresenter")
    }

    // :: Public Instance Fields


    // :: Internal Instance Fields

    private val cart: CartManager = app.cart!!
    private var ownerSlot: ScopeSlot? = null
    private var pendingErrorClear: Registration? = null

    /** The rows alive, by product: a row that stays is reused, so only what changed in it repaints. */
    private val rows = LinkedHashMap<Long, CartItemScope>()

    init {
        scope.onBuy.bind { onBuy() }
        scope.onOpenProducts.bind { onOpenProducts() }
    }

    // :: Cube API

    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
        syncRows()

        // read on every call: a reused presenter goes where its parent puts it now, not where it was first put
        val keys = CartKeys(app, intent)
        ownerSlot = keys.parentSlot

        // an attribute in transit: it comes with the navigation that added too much, and with no other
        if (keys.quantityLimited) {
            alertQuantityLimited()
            LOG.info("applyParameters.alertQuantityLimited: {}", scope.error?.message)
        }

        ownerSlot?.setScope(scope)

        return true
    }

    /** The timer of the message goes with the cart: it would clear the message of a cart no longer shown. */
    override fun release() {
        pendingErrorClear?.remove()
        pendingErrorClear = null
    }

    // :: Rows

    /**
     * Makes the rows follow the cart: reuses the ones whose item stays (by product id), creates the new ones, and
     * forgets the ones whose item left — taken out of the list, they leave the screen.
     */
    private fun syncRows() {
        val items = cart.getCartItems()
        val next = items.map { item ->
            rows.getOrPut(item.id) { newRow(item.id) }.apply {
                name = item.name
                image = item.image
                price = item.price
                quantity = item.quantity
            }
        }
        val alive = items.mapTo(HashSet()) { it.id }
        rows.keys.retainAll(alive)
        scope.rows = next
        scope.total = items.sumOf { it.price * it.quantity }
    }

    private fun newRow(productId: Long): CartItemScope = CartItemScope().also { row ->
        row.id = productId
        row.onRemove.bind { askToRemove(productId) }
        row.onModifyQuantity.bind { onModifyQuantity(productId, it) }
    }

    // :: User Actions

    private fun onModifyQuantity(productId: Long?, quantity: Int?) {
        if (productId == null) {
            errorMalformedProductId()
            LOG.warn("onModifyQuantity.errorMalformedProductId: {}", scope.error?.message)
            return
        }

        if (quantity == null) {
            errorCartQuantityMalformed()
            LOG.warn("onModifyQuantity.errorCartQuantityMalformed: {}", scope.error?.message)
            return
        }

        if (quantity < 1) {
            alertThereIsItemWhichValueIsLessThanOne()
            LOG.warn("onModifyQuantity.alertThereIsItemWhichValueIsLessThanOne: {}", scope.error?.message)
            return
        }

        val kept = cart.modifyProductQuantity(productId, quantity)
        if (kept == null) {
            alertProductNotFound()
            LOG.warn("onModifyQuantity.alertProductNotFound: {}", scope.error?.message)
            return
        }

        syncRows()
        if (kept.limited) {
            alertQuantityLimited()
            LOG.info("onModifyQuantity.alertQuantityLimited: {}", scope.error?.message)
        } else {
            // the change was taken as asked: an earlier message about the cart no longer applies
            scope.error = null
            pendingErrorClear?.remove()
            pendingErrorClear = null
        }
    }

    /** Removing is asked first: the product leaves the cart on yes. */
    private fun askToRemove(productId: Long?) {
        if (productId == null) {
            errorMalformedProductId()
            LOG.warn("askToRemove: {}", scope.error?.message)
            return
        }
        // a row a view still shows after its product left the cart: nothing to ask, nothing to remove
        val item = cart.getCartItems().firstOrNull { it.id == productId } ?: return
        val question = Message.cartRemoveQuestion(product = item.name.orEmpty())
        app.dialogs.confirm(this, question) { yes -> if (yes) onRemove(productId) }
    }

    private suspend fun onRemove(productId: Long?) {
        if (productId == null) {
            errorMalformedProductId()
            LOG.warn("onRemoveProduct: {}", scope.error?.message)
            return
        }

        val modified = cart.removeProduct(productId)
        if (modified) {
            // the rows follow the cart before anything else: a navigation that fails gives the scope back as it was
            // when it started, and it must not bring back the row just removed
            syncRows()
            if (cart.getSize() == 0) {
                HomeKeys(app).flip()
            }
        }
    }

    private suspend fun onOpenProducts() {
        HomeKeys(app).flip()
    }

    /**
     * Buys what is in the cart, if it costs what the user is looking at.
     *
     * The cart shows each product at the price it had when it went in, and the server charges what the product costs
     * when the purchase is recorded. So the prices are read again first: when the total they give is the one on
     * screen, the purchase is made, with no notice; when it is another, nothing is bought — the rows and the total
     * take the current prices and the user is told, and buying again confirms it. The totals are compared as they
     * are shown, in cents. A product that no longer exists leaves the cart, and the user is told that instead.
     *
     * Reading the prices and buying are two steps: a price that changes between them is still charged as the server
     * has it. That window is accepted — closing it would take sending the expected prices with the purchase.
     */
    private suspend fun onBuy() {
        if (cart.getSize() == 0) {
            alertPurchaseOfEmptyCart()
            LOG.warn("onBuy: {}", scope.error?.message)
            return
        }

        val shown = cents(scope.total)
        val prices = try {
            app.fetchPrices(cart.getCartItems().map { it.id })
        } catch (caught: OfflineException) {
            alertDatabaseOffline()
            LOG.error("onBuy.alertDatabaseOffline: {}", scope.error?.message, caught)
            return
        }
        val gone = cart.reprice(prices)
        syncRows()
        if (gone.isNotEmpty()) {
            alertProductNotFound()
            LOG.warn("onBuy.alertProductNotFound: {} (products {})", scope.error?.message, gone)
            return
        }
        if (cents(scope.total) != shown) {
            alertPricesChanged()
            LOG.info("onBuy.alertPricesChanged: the total went from {} to {} cents", shown, cents(scope.total))
            return
        }

        val purchaseId = try {
            cart.commit(app)
        } catch (caught: InvalidCartItemException) {
            alertThereIsItemWhichValueIsLessThanOne()
            LOG.error("onBuy.alertThereIsItemWhichValueIsLessThanOne: {}", scope.error?.message, caught)
            return
        } catch (caught: ProductNotFoundException) {
            // removed after the prices were read: the next attempt reads them again, and the cart loses the product
            alertProductNotFound()
            LOG.warn("onBuy.alertProductNotFound: {}", scope.error?.message, caught)
            return
        } catch (caught: OfflineException) {
            alertDatabaseOffline()
            LOG.error("onBuy.alertDatabaseOffline: {}", scope.error?.message, caught)
            return
        }

        // The purchase is made. From here on nothing may tell the user to try again: the rows follow the cart, now
        // empty, even if the receipt cannot be shown (that failure is the application's unexpected-error alert).
        try {
            ReceiptKeys(app).apply {
                this.purchaseId = purchaseId
                purchaseMade = true
            }.flip()
        } finally {
            syncRows()
        }
    }

    /** [amount] as the views show it: with two decimal places. */
    private fun cents(amount: Double): Long = (amount * 100).roundToLong()

    // :: Message Methods

    /**
     * Clears the message in a while. The timer is swapped once the navigation that asked for it (the cart opened with
     * the quantity limited) is accepted: a navigation that fails gives the earlier message back, and its timer with it.
     */
    private fun clearErrorAfterDelay() = app.afterCommit {
        pendingErrorClear?.remove()
        // a navigation accepted may have left this screen behind: a released presenter schedules nothing
        if (isReleased) return@afterCommit
        // as an action: never in the middle of a navigation, which a failure would undo along with the clearing
        pendingErrorClear = ScheduledExecutor.BEAN.get().schedule({
            app.launchAction {
                scope.error = null
            }
        }, 3.seconds)
    }

    private fun alertThereIsItemWhichValueIsLessThanOne() {
        scope.error = ScopeError(1, Message.errorCartQuantityBelowOne())
        clearErrorAfterDelay()
    }

    private fun alertProductNotFound() {
        scope.error = ScopeError(2, Message.errorCartProductNotFound())
        clearErrorAfterDelay()
    }

    private fun alertPurchaseOfEmptyCart() {
        scope.error = ScopeError(3, Message.errorCartEmptyPurchase())
        clearErrorAfterDelay()
    }

    private fun alertDatabaseOffline() {
        scope.error = ScopeError(4, Message.errorDatabaseOffline())
        clearErrorAfterDelay()
    }

    /** Not an error of the cart: the user is to look at the new total before buying, so it is an alert to close. */
    private fun alertPricesChanged() {
        scope.error = null
        app.dialogs.alert(this, AlertSeverity.WARNING, Message.errorCartPricesChanged())
    }

    /** Not a refusal: the quantity was kept at the most a cart takes, and the user is told which that is. */
    private fun alertQuantityLimited() {
        scope.error = ScopeError(8, Message.errorCartQuantityAboveMaximum(CartManager.MAX_QUANTITY))
        clearErrorAfterDelay()
    }

    private fun errorMalformedProductId() {
        scope.error = ScopeError(5, Message.errorCartProductMalformed())
        clearErrorAfterDelay()
    }

    private fun errorCartQuantityMalformed() {
        scope.error = ScopeError(6, Message.errorCartQuantityMalformed())
        clearErrorAfterDelay()
    }
}
