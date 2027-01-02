package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.sample.CatalogQuery
import br.com.wdc.framework.api.sample.LogoQuery
import br.com.wdc.framework.api.sample.ORDER_CONTRACTS
import br.com.wdc.framework.api.sample.OrderForget
import br.com.wdc.framework.api.sample.OrderQuery
import br.com.wdc.framework.api.sample.OrdersQuery
import br.com.wdc.framework.api.sample.PlaceOrder
import br.com.wdc.framework.domain.transaction.TransactionService

/**
 * The shop of the tests put together: its orders, an implementation for each of its actions, and the invoker that
 * runs them, for the customer each session's token names ([Customers]). It also counts the calls of [PlaceOrder] and
 * keeps the context of the last call of [OrderQuery] or [CatalogQuery]. A test that needs [PlaceOrder] to fail in some
 * way gives an implementation of its own ([placeOrder]).
 */
class Shop(
    placeOrder: ApiCallFactory<PlaceOrder, Long>? = null,
    /** Who the tokens name: the tests' customers, unless a test says otherwise. */
    authenticator: ApiAuthenticator = Customers,
    /** The transactions the writes run in: none of their own, unless a test counts them. */
    transactions: TransactionService = DirectTransactions,
) {

    val orders = OrderStore()

    /** How many calls of [PlaceOrder] reached its implementation. */
    @Volatile
    var placeOrderCalls = 0
        private set

    /** The context the last call of [OrderQuery] or [CatalogQuery] was made with. */
    @Volatile
    var lastContext: ApiContext? = null

    val registry = ApiRegistry({ transactions }, authenticator).apply {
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

    val invoker = registry.invoker()
}
