package br.com.wdc.store.presentation.presenter

import br.com.wdc.framework.domain.action.ActionException
import br.com.wdc.framework.domain.action.run
import br.com.wdc.framework.domain.pagination.Page
import br.com.wdc.store.domain.action.Checkout
import br.com.wdc.store.domain.action.CheckoutLine
import br.com.wdc.store.domain.action.PageRequest
import br.com.wdc.store.domain.action.StoreActions
import br.com.wdc.store.domain.exception.InvalidCartItemException
import br.com.wdc.store.presentation.exception.ProductNotFoundException
import br.com.wdc.store.presentation.presenter.restricted.cart.structs.CartItem
import br.com.wdc.store.presentation.presenter.restricted.home.structs.PurchaseInfo
import br.com.wdc.store.presentation.presenter.restricted.products.structs.ProductInfo
import br.com.wdc.store.presentation.presenter.restricted.receipt.structs.ReceiptForm

/*
 * What the presenters ask the server, in the presentation's terms: each runs one of [StoreActions] on the app's
 * runner ([RootPresenter.actions]) and turns what it answers into the scopes' values, and a failure it declares into
 * the presentation's exception for it. None names the user: the action is for the session's.
 */

/** One product, with its description; [ProductNotFoundException] if it does not exist. */
suspend fun RootPresenter.fetchProduct(productId: Long): ProductInfo {
    val product = try {
        actions.run(StoreActions.product, productId)
    } catch (caught: ActionException) {
        if (caught.error == StoreActions.ProductNotFound) throw ProductNotFoundException()
        throw caught
    }
    return ProductInfo.of(product)
}

/** The products by name, without their descriptions. */
suspend fun RootPresenter.fetchProducts(): List<ProductInfo> = actions.run(StoreActions.products).map(ProductInfo::of)

/** What each of [productIds] costs now, by product id; a product that no longer exists is not in the answer. */
suspend fun RootPresenter.fetchPrices(productIds: Collection<Long>): Map<Long, Double> {
    if (productIds.isEmpty()) return emptyMap()
    return actions.run(StoreActions.prices, productIds.distinct()).associate { it.productId to it.price }
}

/** One page of the user's statement, from the most recent purchase to the oldest. */
suspend fun RootPresenter.fetchPurchases(page: Int, pageSize: Int): Page<PurchaseInfo> {
    val answer = actions.run(StoreActions.purchases, PageRequest(page, pageSize))
    return Page(answer.items.map(PurchaseInfo::of), answer.page, answer.totalPages, answer.totalItems)
}

/** The receipt of one of the user's purchases, or `null`: someone else's is the same as one that does not exist. */
suspend fun RootPresenter.fetchReceipt(purchaseId: Long): ReceiptForm? =
    actions.run(StoreActions.receipt, purchaseId)?.let(ReceiptForm::of)

/**
 * The user buys [items], at what each product costs when it is recorded; answers the purchase id. The same
 * [checkoutId] again answers the purchase it already made: that is how a checkout whose answer was lost is retried.
 * [InvalidCartItemException] for a cart the server refuses (empty, a quantity below 1); [ProductNotFoundException]
 * for a product gone.
 */
suspend fun RootPresenter.checkout(checkoutId: String, items: List<CartItem>): Long = try {
    actions.run(StoreActions.checkout, Checkout(checkoutId, items.map { CheckoutLine(it.id, it.quantity) }))
} catch (caught: ActionException) {
    when (caught.error) {
        StoreActions.InvalidCartItem -> throw InvalidCartItemException()
        StoreActions.ProductNotFound -> throw ProductNotFoundException()
        else -> throw caught
    }
}
