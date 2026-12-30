package br.com.wdc.framework.api.sample

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.Codecs
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.ParamType
import br.com.wdc.framework.api.answer

/** The caller's orders, filtered by the query. */
data class OrdersQuery(
    val item: String? = null,
    val ids: List<Long> = emptyList(),
) : ApiAction<OrdersQuery.Outcome> {
    override val contract get() = Contract

    data class Outcome(val orders: List<OrderStructs.Order>, val timing: ApiTiming)

    companion object Contract : ActionContract<OrdersQuery, List<OrderStructs.Order>, Outcome>(
        HttpMethod.GET, "/orders/mine", "order", "The caller's orders",
        answer = answer(Codecs.listOf(OrderStructs.Order)),
    ) {
        private val item = query("item", ParamType.STRING, "Only the orders with this item")
        private val ids = queryList("id", ParamType.LONG, "Only these orders")
        override fun write(request: ActionRequest, action: OrdersQuery) {
            request[item] = action.item
            request[ids] = action.ids
        }
        override fun read(request: ActionRequest) = OrdersQuery(request[item], request[ids])
        override fun outcome(reply: ApiReply<List<OrderStructs.Order>>) = Outcome(reply.body, reply.timing)
    }
}
