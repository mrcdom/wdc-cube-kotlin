package br.com.wdc.framework.api.sample

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.ParamType
import br.com.wdc.framework.api.answer

/** One of the caller's orders, by its id in the path. */
data class OrderQuery(val orderId: Long) : ApiAction<OrderQuery.Outcome> {
    override val contract get() = Contract

    data class Outcome(val order: OrderStructs.Order, val timing: ApiTiming)

    companion object Contract : ActionContract<OrderQuery, OrderStructs.Order, Outcome>(
        HttpMethod.GET, "/orders/{orderId}", "order", "One of the caller's orders",
        answer = answer(OrderStructs.Order), errors = listOf(OrderStructs.Error.NOT_FOUND),
    ) {
        private val orderId = path("orderId", ParamType.LONG, "The order")
        override fun write(request: ActionRequest, action: OrderQuery) { request[orderId] = action.orderId }
        override fun read(request: ActionRequest) = OrderQuery(request[orderId])
        override fun outcome(reply: ApiReply<OrderStructs.Order>) = Outcome(reply.body, reply.timing)
    }
}
