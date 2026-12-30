package br.com.wdc.store.presentation.presenter.restricted.home


import br.com.wdc.framework.api.Api
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.util.PageCount
import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.Delivery
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.ScopeError
import br.com.wdc.framework.cube.ScopeSlot
import br.com.wdc.framework.domain.pagination.Page
import br.com.wdc.store.presentation.StorageKeys
import br.com.wdc.store.presentation.StoreApplication
import br.com.wdc.store.presentation.exception.ProductNotFoundException
import br.com.wdc.store.presentation.exception.PurchaseNotFoundException
import br.com.wdc.store.presentation.i18n.Message
import br.com.wdc.store.presentation.i18n.errorHomeProductNotFound
import br.com.wdc.store.presentation.i18n.errorHomeProductRequired
import br.com.wdc.store.presentation.i18n.errorHomeReceiptNotFound
import br.com.wdc.store.presentation.i18n.errorHomeReceiptRequired
import br.com.wdc.store.presentation.i18n.homeSignOutQuestion
import br.com.wdc.store.presentation.presenter.fetchProduct
import br.com.wdc.store.presentation.presenter.fetchProducts
import br.com.wdc.store.presentation.presenter.fetchPurchases
import br.com.wdc.store.presentation.presenter.hasApiError
import br.com.wdc.store.presentation.presenter.open.login.LoginKeys
import br.com.wdc.store.presentation.presenter.restricted.cart.CartKeys
import br.com.wdc.store.presentation.presenter.restricted.cart.CartManager
import br.com.wdc.store.presentation.presenter.restricted.home.structs.PurchaseInfo
import br.com.wdc.store.presentation.presenter.restricted.products.ProductKeys
import br.com.wdc.store.presentation.presenter.restricted.products.structs.ProductInfo
import br.com.wdc.store.presentation.presenter.restricted.receipt.ReceiptKeys
import kotlinx.coroutines.CancellationException

class HomePresenter(app: StoreApplication) : AbstractCubePresenter<StoreApplication, HomeScope>(app, HomeScope()) {

    companion object {
        private val LOG = Log.getLogger("HomePresenter")
        private val NOOP: () -> Unit = {}


        /** The most purchases a page of the panel asks for, whatever capacity its view tells. */
        const val MAX_PAGE_SIZE = 1_000
    }

    // :: Public Instance Fields


    // :: Internal Instance Fields

    private val contentSlot = ScopeSlot { setContent(it) }

    private var cart: CartManager? = null

    // the two panels: segments of the home scope, without presenters of their own
    private val products = ProductsPanelScope()
    private val purchases = PurchasesPanelScope()
    private var onCartCommitListenerRemover: () -> Unit = NOOP
    private var onCartChangeListenerRemover: () -> Unit = NOOP

    /** The products, loaded off the turn of the actions: a slow server does not hold the screen. */
    private val productsLoad = delivery<List<ProductInfo>>(
        failed = { caught -> loadFailed("products", caught) },
    ) { products.products = it }

    /**
     * A page of purchases, off the turn too: the page asked last is the one shown. The history completes the Home: the
     * Home is drawn without waiting for it ([Delivery.complementary]).
     */
    private val purchasesLoad = delivery<PurchasesPage>(
        failed = { caught -> loadFailed("purchases", caught) },
    ) { shown ->
        purchases.page = shown.index
        purchases.totalCount = shown.page.totalItems
        purchases.purchases = shown.page.items
    }.complementary()

    init {
        scope.onExit.bind { askToExit() }
        scope.onOpenCart.bind { onOpenCart() }

        products.onOpenProduct.bind { onOpenProduct(it) }

        // not navigations: the guard republishes the address, which follows the page
        purchases.onOpenReceipt.bind { onOpenReceipt(it) }
        purchases.onPageChange.bind { onPageChange(it) }
        purchases.onItemSizeCapacityChanged.bind { onItemSizeCapacityChanged(it) }
    }

    // :: Cube API

    override fun release() {
        app.cart = null

        onCartCommitListenerRemover()
        onCartCommitListenerRemover = NOOP

        onCartChangeListenerRemover()
        onCartChangeListenerRemover = NOOP
    }

    override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
        if (initialization) {
            scope.nickName = app.subject?.nickName

            loadProducts()
            scope.productsPanel = products
            // the purchases come with the view's first capacity
            scope.purchasesPanel = purchases

            cart = CartManager()
            restoreCart()
            onCartCommitListenerRemover = cart!!.addCommitListener(::onCartCommited)
            onCartChangeListenerRemover = cart!!.addChangeListener(::onCartChanged)
            app.cart = cart
            scope.cartItemCount = cart!!.getItemCount()
        }

        // read on every call: a reused presenter goes where its parent puts it now, not where it was first put
        HomeKeys(app, intent).showInParent(scope)

        // the page the address asks for; the panel loads it now, or once its view tells its capacity
        restorePage(HomeKeys(app, intent).purchasesPage)

        if (deepest) {
            setContent(null)
        } else {
            HomeKeys(app, intent).withParentSlot(contentSlot)
        }

        return true
    }

    override fun publishParameters(intent: CubeIntent) {
        HomeKeys(app, intent).purchasesPage = purchases.page
    }

    // :: User Actions

    private suspend fun onCartCommited() {
        loadProducts()
        changePage(1)
    }

    private fun onCartChanged() {
        scope.cartItemCount = cart?.getItemCount() ?: 0
        saveCart()
    }

    /**
     * Restores the cart the session kept: a page reload starts the application again, not the session. The products
     * are read again, so names and prices are current; a cart kept for another user is ignored. A product that
     * cannot be read (gone, or the network with it) stays out: the home opens without it. An expired session is not a
     * product that cannot be read: it goes on, and the user is signed out.
     */
    private suspend fun restoreCart() {
        val snapshot = CartManager.Snapshot.parse(app.clientSessionStore().get(StorageKeys.CART)) ?: return
        if (snapshot.userId != app.subject?.id) return
        for ((productId, quantity) in snapshot.quantities) {
            try {
                cart!!.addProduct(app.fetchProduct(productId), quantity)
            } catch (_: ProductNotFoundException) {
                LOG.info("restoreCart: product {} is no longer available", productId)
            } catch (caught: CancellationException) {
                throw caught
            } catch (caught: Exception) {
                if (caught.hasApiError(Api.Error.SESSION_EXPIRED)) throw caught
                LOG.warn("restoreCart: product {} could not be read: {}", productId, caught.message)
            }
        }
    }

    private fun saveCart() {
        val cart = cart ?: return
        val userId = app.subject?.id ?: return
        if (cart.getSize() == 0) {
            app.clientSessionStore().remove(StorageKeys.CART)
        } else {
            app.clientSessionStore().set(StorageKeys.CART, cart.snapshot(userId).format())
        }
    }

    /** Opens the receipt of a purchase: the purchases panel's action. */
    private suspend fun onOpenReceipt(purchaseId: Long?) {
        clearError()
        if (purchaseId == null || purchaseId <= 0) {
            alertPurchaseIdRequired()
            LOG.warn("onOpenReceipt: {}", scope.error?.message)
            return
        }

        try {
            ReceiptKeys(app).apply { this.purchaseId = purchaseId }.flip()
        } catch (caught: PurchaseNotFoundException) {
            alertPurchaseNotFound()
            LOG.warn("{}: purchaseId={}", scope.error?.message, purchaseId)
        }
    }

    /** Opens a product: the products panel's action. */
    private suspend fun onOpenProduct(productId: Long?) {
        clearError()
        if (productId == null || productId <= 0) {
            alertProductIdRequired()
            LOG.warn("onOpenProduct: {}", scope.error?.message)
            return
        }

        try {
            ProductKeys(app).apply { this.productId = productId }.flip()
        } catch (caught: ProductNotFoundException) {
            alertProductNotFound()
            LOG.warn("{}: productId={}", scope.error?.message, productId)
        }
    }

    private suspend fun onOpenCart() {
        clearError()
        CartKeys(app).flip()
    }

    /** A page of the purchases panel: the panel's action. One the view does not name changes nothing. */
    private suspend fun onPageChange(page: Int?) {
        clearError()
        if (page == null) return
        changePage(page)
    }

    /** How many purchases the panel's view fits: the panel's action. One the view does not name changes nothing. */
    private suspend fun onItemSizeCapacityChanged(capacity: Int?) {
        if (capacity == null) return
        changeCapacity(capacity)
    }

    /** Signing out empties the cart: asked first. */
    private fun askToExit() {
        clearError()
        app.dialogs.confirm(this, Message.homeSignOutQuestion()) { yes -> if (yes) onExit() }
    }

    private suspend fun onExit() {
        clearError()
        cart!!.clear()
        app.endSession()
        setContent(null)

        LoginKeys(app).flip()
    }

    // :: Messages

    /** What the last action complained about is over when the user does something else. */
    private fun clearError() {
        scope.error = null
    }

    private fun alertProductNotFound() {
        scope.error = ScopeError(3, Message.errorHomeProductNotFound())
    }

    private fun alertPurchaseNotFound() {
        scope.error = ScopeError(5, Message.errorHomeReceiptNotFound())
    }

    private fun alertProductIdRequired() {
        scope.error = ScopeError(6, Message.errorHomeProductRequired())
    }

    private fun alertPurchaseIdRequired() {
        scope.error = ScopeError(7, Message.errorHomeReceiptRequired())
    }

    // :: Slots

    private fun setContent(content: Scope?) {
        if (scope.content !== content) {
            scope.content = content

            // back to the home's own panels: reload the purchases
            if (content == null) loadPurchases()
        }
    }

    // :: Products panel

    private fun loadProducts() {
        productsLoad.start { app.fetchProducts() }
    }

    /**
     * A load that failed leaves the panel as it was, and goes to the log only: the Home stays usable. An expired session
     * still signs the user out.
     */
    private fun loadFailed(what: String, caught: Exception) {
        if (caught.hasApiError(Api.Error.SESSION_EXPIRED)) throw caught
        LOG.error("Failed to load {}", what, caught)
    }

    // :: Purchases panel

    /**
     * The page the address asks for. Loaded now if it changed and the view already told its capacity; otherwise with
     * the first capacity.
     */
    private fun restorePage(page: Int) {
        val requested = page.coerceIn(1, HomeKeys.MAX_PURCHASES_PAGE)
        if (requested == purchases.page) return
        purchases.page = requested
        if (purchases.pageSize > 0) loadPurchases()
    }

    private fun changePage(page: Int) {
        purchases.page = page.coerceIn(1, HomeKeys.MAX_PURCHASES_PAGE)
        loadPurchases()
    }

    private fun changeCapacity(capacity: Int) {
        val newPageSize = capacity.coerceIn(1, MAX_PAGE_SIZE)
        if (newPageSize != purchases.pageSize) {
            // the first capacity keeps the page the address asked for; a later change goes back to the first page
            if (purchases.pageSize > 0) purchases.page = 1
            purchases.pageSize = newPageSize
            loadPurchases()
        }
    }

    /** The page shown, counted from 1, and what the server answered for it. */
    private class PurchasesPage(val index: Int, val page: Page<PurchaseInfo>)

    /** The client's time zone changed: the purchases' days are made in it, so the page shown is read again. */
    internal fun timeZoneChanged() = loadPurchases()

    /**
     * Loads the page the panel asks for, with the size its view told; what the call needs is read here, as it starts,
     * since the call runs off the turn.
     */
    private fun loadPurchases() {
        if (app.subject == null || purchases.pageSize <= 0) return
        val asked = purchases.page
        val pageSize = purchases.pageSize
        val zone = app.timeZone
        purchasesLoad.start {
            // the panel counts from 1, as a person does; the action from 0, as its query does
            val page = app.fetchPurchases(asked - 1, pageSize, zone)
            // with no purchase there is one page, the empty one
            val last = PageCount(page.totalItems.toLong(), pageSize).pages
            if (asked <= last) {
                PurchasesPage(asked, page)
            } else {
                // the page asked for is past the end (the view capacity changed, or purchases disappeared): show the
                // last one, with its items — the answer above is the one of the page that does not exist
                PurchasesPage(last, app.fetchPurchases(last - 1, pageSize, zone))
            }
        }
    }
}
