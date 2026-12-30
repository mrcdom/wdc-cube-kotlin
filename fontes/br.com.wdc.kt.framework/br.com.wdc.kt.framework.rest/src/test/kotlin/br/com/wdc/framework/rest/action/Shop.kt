package br.com.wdc.framework.rest.action

import br.com.wdc.framework.api.server.ApiContext
import br.com.wdc.framework.api.server.ApiCallFactory
import br.com.wdc.framework.api.server.ApiInvoker
import br.com.wdc.framework.api.server.ApiRegistry

/**
 * The shop of the tests put together: its orders, an implementation for each of its actions, and the invoker that
 * runs them. A test that needs [PlaceOrder] to fail in some way gives an implementation of its own ([placeOrder]).
 */
class Shop(placeOrder: ApiCallFactory<String, PlaceOrder, Long>? = null) {

    val orders = OrderStore()

    /** How many calls of [PlaceOrder] reached its implementation. */
    @Volatile
    var placeOrderCalls = 0
        private set

    /** The context the last call of [OrderQuery] or [CatalogQuery] was made with. */
    @Volatile
    var lastContext: ApiContext<String>? = null

    val registry = ApiRegistry<String>().apply {
        register(PlaceOrder, { context ->
            placeOrderCalls++
            placeOrder?.invoke(context) ?: PlaceOrderImpl(context, orders)
        })
        register(OrderQuery, { context -> lastContext = context; OrderQueryImpl(context, orders) })
        register(OrdersQuery, { OrdersQueryImpl(it, orders) })
        register(OrderForget, { OrderForgetImpl(it, orders) })
        register(CatalogQuery, { context -> lastContext = context; CatalogQueryImpl(context) })
        register(LogoQuery, ::LogoQueryImpl)
        requireExactly(ORDER_CONTRACTS)
    }

    val invoker = ApiInvoker(registry) { DirectTransactions }
}
