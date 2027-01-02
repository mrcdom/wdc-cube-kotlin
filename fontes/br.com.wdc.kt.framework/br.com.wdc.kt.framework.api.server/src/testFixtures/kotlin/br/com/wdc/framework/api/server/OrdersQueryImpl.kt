package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.sample.OrderStructs
import br.com.wdc.framework.api.sample.OrdersQuery

/** The caller's orders, those with an item when one is asked for, and among the ids asked for, if any. */
class OrdersQueryImpl(context: ApiContext, private val orders: OrderStore) :
    ApiCall<OrdersQuery, List<OrderStructs.Order>> {

    private val customer = context.user?.userName

    override suspend fun run(action: OrdersQuery): List<OrderStructs.Order> =
        orders.all(customer, action.item, action.ids)
}
