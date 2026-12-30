package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.sample.OrderForget

/** Forgets one of the caller's orders: someone else's stays. */
class OrderForgetImpl(context: ApiContext, private val orders: OrderStore) : ApiCall<OrderForget, Unit> {

    private val customer = context.user?.userName

    override suspend fun run(action: OrderForget) = orders.forget(action.orderId, customer)
}
