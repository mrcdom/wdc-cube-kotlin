package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.sample.OrderStructs
import br.com.wdc.framework.api.sample.PlaceOrder

/**
 * Places an order for the caller, whoever the order names: never an empty one, nor one with an item sold out. The
 * answer carries the order's id in a header of its own.
 */
class PlaceOrderImpl(private val context: ApiContext, private val orders: OrderStore) :
    ApiCall<PlaceOrder, Long> {

    private val customer = context.requireUser().userName.orEmpty()

    override suspend fun run(action: PlaceOrder): Long {
        val items = action.order.items
        if (items.isEmpty()) throw ApiException(OrderStructs.Error.EMPTY_ORDER)
        if (SOLD_OUT in items) throw ApiException(OrderStructs.Error.SOLD_OUT, "No balls left", mapOf("item" to "ball"))
        val id = orders.place(action.order.copy(customer = customer))
        context.header("X-Order", id.toString())
        return id
    }

    private companion object {
        /** The item that is never in stock. */
        const val SOLD_OUT = "sold out"
    }
}
