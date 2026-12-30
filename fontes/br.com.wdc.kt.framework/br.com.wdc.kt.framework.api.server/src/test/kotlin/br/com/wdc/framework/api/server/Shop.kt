package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.sample.CatalogQuery
import br.com.wdc.framework.api.sample.LogoQuery
import br.com.wdc.framework.api.sample.ORDER_CONTRACTS
import br.com.wdc.framework.api.sample.OrderForget
import br.com.wdc.framework.api.sample.OrderQuery
import br.com.wdc.framework.api.sample.OrdersQuery
import br.com.wdc.framework.api.sample.PlaceOrder

/**
 * The shop of the tests put together: its orders, an implementation for each of its actions, and the invoker that
 * runs them, for the customer each session's token names ([Customers]). A test that needs [PlaceOrder] to fail in some way gives an implementation of its own ([placeOrder]).
 */
class Shop(
    placeOrder: ApiCallFactory<PlaceOrder, Long>? = null,
    /** Who the tokens name: the tests' customers, unless a test says otherwise. */
    authenticator: ApiAuthenticator = Customers,
) {

    val orders = OrderStore()

    val registry = ApiRegistry(authenticator).apply {
        register(PlaceOrder, placeOrder ?: { PlaceOrderImpl(it, orders) })
        register(OrderQuery, { OrderQueryImpl(it, orders) })
        register(OrdersQuery, { OrdersQueryImpl(it, orders) })
        register(OrderForget, { OrderForgetImpl(it, orders) })
        register(CatalogQuery, ::CatalogQueryImpl)
        register(LogoQuery, ::LogoQueryImpl)
        requireExactly(ORDER_CONTRACTS)
    }

    val invoker = ApiInvoker(registry) { DirectTransactions }
}
