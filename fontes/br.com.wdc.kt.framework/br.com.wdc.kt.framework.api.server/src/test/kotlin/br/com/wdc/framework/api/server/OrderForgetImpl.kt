package br.com.wdc.framework.api.server

/** Forgets one of the caller's orders: someone else's stays. */
class OrderForgetImpl(context: ApiContext<String>, private val orders: OrderStore) : ApiCall<OrderForget, Unit> {

    private val customer = context.caller

    override suspend fun run(action: OrderForget) = orders.forget(action.orderId, customer)
}
