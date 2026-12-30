package br.com.wdc.framework.api.sample

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.Codecs
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.answer
import kotlin.reflect.typeOf

/** Places an order for the caller: a write, with a body, an answer and errors of its own. */
data class PlaceOrder(val order: OrderStructs.Order) : ApiAction<PlaceOrder.Outcome> {
    override val contract get() = Contract

    data class Outcome(val orderId: Long, val timing: ApiTiming)

    companion object Contract : ActionContract<PlaceOrder, Long, Outcome>(
        HttpMethod.POST, "/orders", "order", "Places an order for the caller",
        answer = answer(Codecs.LONG), errors = listOf(OrderStructs.Error.EMPTY_ORDER, OrderStructs.Error.SOLD_OUT),
    ) {
        private val order = body(OrderStructs.Order, typeOf<OrderStructs.Order>(), "The order")
        override fun write(request: ActionRequest, action: PlaceOrder) = request.body(order, action.order)
        override fun read(request: ActionRequest) = PlaceOrder(request.body(order))
        override fun outcome(reply: ApiReply<Long>) = Outcome(reply.body, reply.timing)
    }
}
