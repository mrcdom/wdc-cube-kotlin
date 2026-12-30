package br.com.wdc.framework.rest.action

import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.server.ApiContext
import br.com.wdc.framework.api.server.ApiCall

/** One of the caller's orders: someone else's is `order.NOT_FOUND`. */
class OrderQueryImpl(context: ApiContext<String>, private val orders: OrderStore) :
    ApiCall<OrderQuery, OrderStructs.Order> {

    private val customer = context.caller

    override suspend fun run(action: OrderQuery): OrderStructs.Order =
        orders.find(action.orderId, customer) ?: throw ApiException(OrderStructs.Error.NOT_FOUND)
}
