package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.sample.OrderQuery
import br.com.wdc.framework.api.sample.OrderStructs

/** One of the caller's orders: someone else's is `order.NOT_FOUND`. */
class OrderQueryImpl(context: ApiContext<String>, private val orders: OrderStore) :
    ApiCall<OrderQuery, OrderStructs.Order> {

    private val customer = context.caller

    override suspend fun run(action: OrderQuery): OrderStructs.Order =
        orders.find(action.orderId, customer) ?: throw ApiException(OrderStructs.Error.NOT_FOUND)
}
