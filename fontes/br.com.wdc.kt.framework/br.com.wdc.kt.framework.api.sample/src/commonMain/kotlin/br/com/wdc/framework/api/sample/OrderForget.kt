package br.com.wdc.framework.api.sample

import br.com.wdc.framework.api.ActionAnswer
import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.ParamType

/** Forgets one of the caller's orders: a write with no answer. */
data class OrderForget(val orderId: Long) : ApiAction<OrderForget.Outcome> {
    override val contract get() = Contract

    data class Outcome(val timing: ApiTiming)

    companion object Contract : ActionContract<OrderForget, Unit, Outcome>(
        HttpMethod.DELETE, "/orders/{orderId}", "order", "Forgets one of the caller's orders",
        answer = ActionAnswer.none(),
    ) {
        private val orderId = path("orderId", ParamType.LONG, "The order")
        override fun write(request: ActionRequest, action: OrderForget) { request[orderId] = action.orderId }
        override fun read(request: ActionRequest) = OrderForget(request[orderId])
        override fun outcome(reply: ApiReply<Unit>) = Outcome(reply.timing)
    }
}
