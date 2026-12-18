package br.com.wdc.store.domain.action

import br.com.wdc.framework.domain.action.Action
import br.com.wdc.framework.domain.action.ActionCodec
import br.com.wdc.framework.domain.action.ActionError

/**
 * The use cases the WDC Store's server offers its presentation: the only way the presentation reaches the data, inside
 * the server (the remote views) or from a client over HTTP (`POST /api/action/<path>`).
 *
 * Each action is for the user who calls it — the one the session or the token says, never one a request names —, and
 * each answers types of its own, with the fields its screen shows: no client asks for a query or a projection the
 * server did not foresee. Their implementation is the server's (`StoreActionHandlers`, in the persistence).
 */
object StoreActions {

    /** [product] for a product that does not exist; [checkout] for a line of one. */
    val ProductNotFound = ActionError("productNotFound", status = 404)

    /** [checkout] for an empty cart, a quantity below 1, too many lines, or a checkout id that is none. */
    val InvalidCartItem = ActionError("invalidCartItem")

    /** The products by name, without their descriptions, at most 1000. */
    val products = Action.query<Unit, List<ProductSummary>>(
        path = "/catalog/products",
        summary = "The products by name, without their descriptions, at most 1000",
        request = ActionCodec.unit,
        response = ActionCodec.list(ProductSummary),
    )

    /** One product, with its description. */
    val product = Action.query<Long, ProductDetails>(
        path = "/catalog/product",
        summary = "One product by id, with its description",
        request = ActionCodec.long,
        response = ProductDetails,
        errors = listOf(ProductNotFound),
    )

    /** What each of the products costs now; a product that no longer exists is not in the answer. */
    val prices = Action.query<List<Long>, List<ProductPrice>>(
        path = "/catalog/prices",
        summary = "What each of the products, by id, costs now; one that no longer exists is not in the answer",
        request = ActionCodec.list(ActionCodec.long),
        response = ActionCodec.list(ProductPrice),
    )

    /** One page of the caller's statement, from the most recent purchase to the oldest. */
    val purchases = Action.query<PageRequest, PurchasePage>(
        path = "/purchases/page",
        summary = "One page of the caller's purchases, from the most recent to the oldest",
        request = PageRequest,
        response = PurchasePage,
    )

    /**
     * The receipt of one of the caller's purchases, or `null`: someone else's purchase is the same as one that does
     * not exist.
     */
    val receipt = Action.query<Long, Receipt?>(
        path = "/purchases/receipt",
        summary = "The receipt of one of the caller's purchases, by id; null when the caller has no such purchase",
        request = ActionCodec.long,
        response = ActionCodec.nullable(Receipt),
    )

    /**
     * The caller buys the lines, in one transaction: the purchase and its items are recorded together, or nothing is.
     * Each item is priced at what its product costs when it is recorded. Answers the purchase's id; a checkout id the
     * caller already bought with answers that purchase, and buys nothing.
     */
    val checkout = Action.command<Checkout, Long>(
        path = "/purchases/checkout",
        summary = "The caller buys the lines at what each product costs now; answers the purchase's id. " +
            "A checkout id already bought with answers that purchase and buys nothing",
        request = Checkout,
        response = ActionCodec.long,
        errors = listOf(InvalidCartItem, ProductNotFound),
    )

    /** Every action, for the server to serve and to check it handles each. */
    val ALL: List<Action<*, *>> = listOf(products, product, prices, purchases, receipt, checkout)
}
