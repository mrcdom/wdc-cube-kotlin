package br.com.wdc.store.presentation.presenter

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiError
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.domain.pagination.Page
import br.com.wdc.store.api.product.ProductListQuery
import br.com.wdc.store.api.product.ProductImageUpdate
import br.com.wdc.store.api.product.ProductPriceUpdate
import br.com.wdc.store.api.product.ProductPricesQuery
import br.com.wdc.store.api.product.ProductQuery
import br.com.wdc.store.api.product.ProductStructs
import br.com.wdc.store.api.purchase.PurchaseCreate
import br.com.wdc.store.api.purchase.PurchaseStructs
import br.com.wdc.store.api.purchase.PurchasesPageQuery
import br.com.wdc.store.api.purchase.ReceiptQuery
import br.com.wdc.store.api.session.SessionQuery
import br.com.wdc.store.api.session.SessionStructs.SignedIn
import br.com.wdc.store.presentation.StoreApplication
import br.com.wdc.store.presentation.exception.ProductNotFoundException
import br.com.wdc.store.presentation.presenter.restricted.cart.structs.CartItem
import br.com.wdc.store.presentation.presenter.restricted.home.structs.PurchaseInfo
import br.com.wdc.store.presentation.presenter.restricted.products.structs.ProductInfo
import br.com.wdc.store.presentation.presenter.restricted.receipt.structs.ReceiptForm
import kotlinx.coroutines.CancellationException

/*
 * What the presenters ask the server, in the presentation's terms: each runs one action of the Store's API
 * ([br.com.wdc.store.api.StoreApi]) on the app's runner ([StoreApplication.actions]) and turns what it answers into the
 * scopes' values. A failure is the [ApiException] the action answered, and the presenters read its code
 * ([hasApiError]); only a product or a purchase that does not exist is the presentation's
 * own exception, as a navigation fails with it. None names the user: the action is for the session's.
 */

/** One product, with its description; [ProductNotFoundException] if it does not exist. */
suspend fun StoreApplication.fetchProduct(productId: Long): ProductInfo {
    val outcome = try {
        call(ProductQuery(productId))
    } catch (caught: ApiException) {
        if (caught.error == ProductStructs.Error.NOT_FOUND) throw ProductNotFoundException()
        throw caught
    }
    return ProductInfo.of(outcome.product)
}

/**
 * Changes the price of a product to [price]; answers the product with it. Only a user holding one of
 * [ProductPriceUpdate.ROLES] may: anyone else is refused with an [ApiException] `api.FORBIDDEN`, as a price the server
 * refuses is with `product.INVALID_PRICE`. [ProductNotFoundException] if the product does not exist.
 */
suspend fun StoreApplication.changePrice(productId: Long, price: Double): ProductInfo {
    val outcome = try {
        call(ProductPriceUpdate(productId, price))
    } catch (caught: ApiException) {
        if (caught.error == ProductStructs.Error.NOT_FOUND) throw ProductNotFoundException()
        throw caught
    }
    return ProductInfo.of(outcome.product)
}

/**
 * Replaces the image of a product with [image]. Only a user holding one of [ProductImageUpdate.ROLES] may: anyone
 * else is refused with an [ApiException] `api.FORBIDDEN`. The server judges the bytes (`product.INVALID_IMAGE`), and a
 * product that does not exist is `product.NOT_FOUND`.
 */
suspend fun StoreApplication.changeImage(productId: Long, image: ByteArray) {
    call(ProductImageUpdate(productId, image))
}

/** The products by name, without their descriptions. */
suspend fun StoreApplication.fetchProducts(): List<ProductInfo> = call(ProductListQuery()).products.map(ProductInfo::of)

/** What each of [productIds] costs now, by product id; a product that no longer exists is not in the answer. */
suspend fun StoreApplication.fetchPrices(productIds: Collection<Long>): Map<Long, Double> {
    if (productIds.isEmpty()) return emptyMap()
    return call(ProductPricesQuery(productIds.distinct())).prices.associate { it.productId to it.price }
}

/** One page of the user's statement, from the most recent purchase to the oldest. */
suspend fun StoreApplication.fetchPurchases(page: Int, pageSize: Int): Page<PurchaseInfo> {
    val answer = call(PurchasesPageQuery(page, pageSize)).page
    return Page(answer.items.map(PurchaseInfo::of), answer.page, answer.totalPages, answer.totalItems)
}

/** The receipt of one of the user's purchases, or `null`: someone else's is the same as one that does not exist. */
suspend fun StoreApplication.fetchReceipt(purchaseId: Long): ReceiptForm? = try {
    ReceiptForm.of(call(ReceiptQuery(purchaseId)).receipt)
} catch (caught: ApiException) {
    if (caught.error == PurchaseStructs.Error.NOT_FOUND) null else throw caught
}

/**
 * The user buys [items], at what each product costs when it is recorded; answers the purchase id. The same
 * [checkoutId] again answers the purchase it already made: that is how a checkout whose answer was lost is retried.
 * A cart the server refuses (empty, a quantity below 1) is an [ApiException] `purchase.INVALID_ITEM`, a product gone
 * `purchase.PRODUCT_NOT_FOUND`.
 */
suspend fun StoreApplication.checkout(checkoutId: String, items: List<CartItem>): Long {
    val checkout = PurchaseCreate.Checkout(checkoutId, items.map { PurchaseCreate.PurchaseLine(it.id, it.quantity) })
    return call(PurchaseCreate(checkout)).purchaseId
}

/**
 * Signs [userName] in ([StoreSession.signIn]); `null` when the user or the password is wrong. A server that cannot reach
 * its data is an [ApiException] `api.UNAVAILABLE`; too many attempts `api.TOO_MANY_REQUESTS`, with the seconds to
 * wait in its `seconds` parameter.
 */
suspend fun StoreApplication.signIn(userName: String, password: String): SignedIn? = session.signIn(userName, password)

/**
 * Signs the user out unless the session still stands, as the same user: for when the user's sessions were ended — the password, the
 * roles or the login changed, or the user was deleted — or such a notice may have been missed. The session is asked
 * for ([SessionQuery]); one the server ended takes the user to the login, as any action refused for it does ([call]).
 * A server that cannot answer leaves the user signed in: the next action tells.
 */
suspend fun StoreApplication.signOutIfChanged() {
    val signedIn = subject ?: return
    try {
        val now = call(SessionQuery()).user
        // the session stands, but for another user: this one's is gone all the same
        if (now.id != signedIn.id) runAction { sessionLost() }
    } catch (e: ApiException) {
        // the session ended: already forgotten, on the way to the login
        if (!e.hasApiError(Api.Error.SESSION_EXPIRED)) LOG.warn("The signed-in user could not be checked: {}", e.message)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        LOG.warn("The signed-in user could not be checked: {}", e.message)
    }
}

/**
 * Runs [action] for the session. The runner renews a token refused as expired once, and goes again
 * ([br.com.wdc.framework.api.ApiSession.renew], [StoreSession.renew]); an action still refused for its session — the
 * server would not renew it, or ended it meanwhile — takes the user to the login ([StoreApplication.sessionLost]), and
 * fails with the [ApiException] `api.SESSION_EXPIRED`.
 */
private suspend fun <O> StoreApplication.call(action: ApiAction<O>): O = try {
    actions.run(action)
} catch (refused: ApiException) {
    // what the user's state changes, it changes in a turn of the actions: a load off the turn calls here too
    if (refused.error == Api.Error.SESSION_EXPIRED && !action.contract.public) runAction { sessionLost() }
    throw refused
}

/** Whether this failure is the action's answer [error]: what a presenter asks of a failure. */
fun Throwable.hasApiError(error: ApiError): Boolean = this is ApiException && this.error == error

private val LOG = Log.getLogger("StoreActionCalls")
