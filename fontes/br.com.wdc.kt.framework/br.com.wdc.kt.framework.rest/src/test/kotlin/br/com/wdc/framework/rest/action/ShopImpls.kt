package br.com.wdc.framework.rest.action

import br.com.wdc.framework.api.server.ApiInvoker
import br.com.wdc.framework.api.server.ApiRegistry

import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.domain.exception.OfflineException

/** The server's side of the shop of the tests: orders by customer, kept in memory. */
class ShopImpls {
    val orders = LinkedHashMap<Long, OrderStructs.Order>()
    var placed = 0
    var offline = false
    var failing = false
    var undeclared = false

    val registry = ApiRegistry<String>().apply {
        on(PlaceOrder) { action ->
            placed++
            if (offline) throw OfflineException(null)
            if (failing) error("a bug")
            if (undeclared) throw ApiException(OrderStructs.Error.NOT_FOUND, "No such order 7")
            if (action.order.items.isEmpty()) throw ApiException(OrderStructs.Error.EMPTY_ORDER)
            if ("sold out" in action.order.items) throw ApiException(OrderStructs.Error.SOLD_OUT, "No balls left", mapOf("item" to "ball"))
            val id = orders.size + 1L
            orders[id] = action.order.copy(customer = requireCaller())
            header("X-Order", id.toString())
            id
        }
        on(OrderQuery) { action ->
            orders[action.orderId]?.takeIf { it.customer == caller } ?: throw ApiException(OrderStructs.Error.NOT_FOUND)
        }
        on(OrdersQuery) { action ->
            orders.filter { (id, order) ->
                order.customer == caller && (action.item == null || action.item in order.items) && (action.ids.isEmpty() || id in action.ids)
            }.values.toList()
        }
        on(OrderForget) { action ->
            if (orders[action.orderId]?.customer == caller) orders.remove(action.orderId)
        }
        on(CatalogQuery) { listOf("coffee maker", "ball") }
        on(LogoQuery) { byteArrayOf(1, 2, 3) }
        requireExactly(ORDER_CONTRACTS)
    }

    val invoker = ApiInvoker(registry)
}
