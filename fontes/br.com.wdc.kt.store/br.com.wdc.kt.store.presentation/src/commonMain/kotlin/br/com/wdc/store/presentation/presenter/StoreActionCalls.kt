package br.com.wdc.store.presentation.presenter

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.domain.exception.OfflineException
import br.com.wdc.framework.domain.exception.TooManyRequestsException
import br.com.wdc.framework.domain.exception.UnauthenticatedException
import br.com.wdc.framework.domain.pagination.Page
import br.com.wdc.store.api.product.ProductListQuery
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
import br.com.wdc.store.domain.exception.InvalidCartItemException
import br.com.wdc.store.presentation.exception.ProductNotFoundException
import br.com.wdc.store.presentation.presenter.restricted.cart.structs.CartItem
import br.com.wdc.store.presentation.presenter.restricted.home.structs.PurchaseInfo
import br.com.wdc.store.presentation.presenter.restricted.products.structs.ProductInfo
import br.com.wdc.store.presentation.presenter.restricted.receipt.structs.ReceiptForm
import kotlinx.coroutines.CancellationException

/*
 * What the presenters ask the server, in the presentation's terms: each runs one action of the Store's API
 * ([br.com.wdc.store.api.StoreApi]) on the app's runner ([RootPresenter.actions]) and turns what it answers into the
 * scopes' values, and an error it declares into the presentation's exception for it. None names the user: the action
 * is for the session's.
 */

/** One product, with its description; [ProductNotFoundException] if it does not exist. */
suspend fun RootPresenter.fetchProduct(productId: Long): ProductInfo {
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
suspend fun RootPresenter.changePrice(productId: Long, price: Double): ProductInfo {
    val outcome = try {
        call(ProductPriceUpdate(productId, price))
    } catch (caught: ApiException) {
        if (caught.error == ProductStructs.Error.NOT_FOUND) throw ProductNotFoundException()
        throw caught
    }
    return ProductInfo.of(outcome.product)
}

/** The products by name, without their descriptions. */
suspend fun RootPresenter.fetchProducts(): List<ProductInfo> = call(ProductListQuery()).products.map(ProductInfo::of)

/** What each of [productIds] costs now, by product id; a product that no longer exists is not in the answer. */
suspend fun RootPresenter.fetchPrices(productIds: Collection<Long>): Map<Long, Double> {
    if (productIds.isEmpty()) return emptyMap()
    return call(ProductPricesQuery(productIds.distinct())).prices.associate { it.productId to it.price }
}

/** One page of the user's statement, from the most recent purchase to the oldest. */
suspend fun RootPresenter.fetchPurchases(page: Int, pageSize: Int): Page<PurchaseInfo> {
    val answer = call(PurchasesPageQuery(page, pageSize)).page
    return Page(answer.items.map(PurchaseInfo::of), answer.page, answer.totalPages, answer.totalItems)
}

/** The receipt of one of the user's purchases, or `null`: someone else's is the same as one that does not exist. */
suspend fun RootPresenter.fetchReceipt(purchaseId: Long): ReceiptForm? = try {
    ReceiptForm.of(call(ReceiptQuery(purchaseId)).receipt)
} catch (caught: ApiException) {
    if (caught.error == PurchaseStructs.Error.NOT_FOUND) null else throw caught
}

/**
 * The user buys [items], at what each product costs when it is recorded; answers the purchase id. The same
 * [checkoutId] again answers the purchase it already made: that is how a checkout whose answer was lost is retried.
 * [InvalidCartItemException] for a cart the server refuses (empty, a quantity below 1); [ProductNotFoundException]
 * for a product gone.
 */
suspend fun RootPresenter.checkout(checkoutId: String, items: List<CartItem>): Long {
    val checkout = PurchaseCreate.Checkout(checkoutId, items.map { PurchaseCreate.PurchaseLine(it.id, it.quantity) })
    return try {
        call(PurchaseCreate(checkout)).purchaseId
    } catch (caught: ApiException) {
        when (caught.error) {
            PurchaseStructs.Error.INVALID_ITEM -> throw InvalidCartItemException()
            PurchaseStructs.Error.PRODUCT_NOT_FOUND -> throw ProductNotFoundException()
            else -> throw caught
        }
    }
}

/**
 * Signs [userName] in ([StoreSession.signIn]); `null` when the user or the password is wrong. A server that cannot reach
 * its data is an [OfflineException], too many attempts a [TooManyRequestsException] with the seconds to wait.
 */
suspend fun RootPresenter.signIn(userName: String, password: String): SignedIn? = presentationErrors {
    session.signIn(userName, password)
}

/**
 * Signs the user out unless the session still stands: for when the user's sessions were ended — the password, the
 * roles or the login changed, or the user was deleted — or such a notice may have been missed. The session is asked
 * for ([SessionQuery]); one the server ended takes the user to the login, as any action refused for it does ([call]).
 * A server that cannot answer leaves the user signed in: the next action tells.
 */
suspend fun RootPresenter.signOutIfChanged() {
    if (subject == null) return
    try {
        call(SessionQuery())
    } catch (_: UnauthenticatedException) {
        // the session ended: already forgotten, on the way to the login
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        LOG.warn("The signed-in user could not be checked: {}", e.message)
    }
}

/**
 * Runs [action] for the session. An action refused for its token (`api.SESSION_EXPIRED`) renews the session and goes
 * **once** more ([StoreSession.renew]); a session the server will not renew takes the user to the login
 * ([RootPresenter.sessionLost]), and the action fails with [UnauthenticatedException].
 */
private suspend fun <O> RootPresenter.call(action: ApiAction<O>): O = presentationErrors {
    val token = session.accessToken
    try {
        actions.run(action)
    } catch (refused: ApiException) {
        if (refused.error != Api.Error.SESSION_EXPIRED || action.contract.public) throw refused
        // what the user's state changes, it changes in a turn of the actions: a load off the turn calls here too
        if (!session.renew(token)) {
            runAction { sessionLost() }
            throw refused
        }
        // the renewal brings the roles the user has now: the screens offer what they allow
        runAction { subject?.roles = session.roles }
        try {
            actions.run(action)
        } catch (again: ApiException) {
            // refused with a token just renewed: the session ended meanwhile
            if (again.error == Api.Error.SESSION_EXPIRED) runAction { sessionLost() }
            throw again
        }
    }
}

/**
 * Turns three errors every action may answer into the exceptions the presentation already treats on its own: a lost
 * session ([UnauthenticatedException], which takes the user to the login), a server that cannot reach its data
 * ([OfflineException]) and too many calls ([TooManyRequestsException], with the seconds to wait). Any other error stays
 * an [ApiException], for the caller or the error message.
 */
private suspend fun <T> presentationErrors(block: suspend () -> T): T = try {
    block()
} catch (caught: ApiException) {
    throw when (caught.error) {
        Api.Error.SESSION_EXPIRED -> UnauthenticatedException(caught.message ?: caught.error.message, caught)
        Api.Error.UNAVAILABLE -> OfflineException(caught)
        Api.Error.TOO_MANY_REQUESTS ->
            TooManyRequestsException(caught.message ?: caught.error.message, caught.params["seconds"]?.toLongOrNull(), caught)
        else -> caught
    }
}

private val LOG = Log.getLogger("StoreActionCalls")
