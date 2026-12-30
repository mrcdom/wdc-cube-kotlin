package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.sample.OrderStructs
import br.com.wdc.framework.domain.exception.OfflineException

/**
 * The orders of the tests' shop, in memory: the repository its implementations reach. Each order belongs to its
 * customer, and one of someone else's is one that does not exist.
 */
class OrderStore {
    private val orders = LinkedHashMap<Long, OrderStructs.Order>()
    private var lastId = 0L

    /** Set: every use fails as the data out of reach does. */
    @Volatile
    var outOfReach = false

    /** The ids of the orders there are, in the order they were placed. */
    val ids: List<Long>
        @Synchronized get() = orders.keys.toList()

    /** Whether there is no order. */
    @Synchronized
    fun isEmpty(): Boolean = orders.isEmpty()

    /** Keeps [order] under a new id, which it answers. */
    @Synchronized
    fun place(order: OrderStructs.Order): Long {
        reach()
        val id = ++lastId
        orders[id] = order
        return id
    }

    /** The order of [customer] with [id]; `null` when there is none. */
    @Synchronized
    fun find(id: Long, customer: String?): OrderStructs.Order? {
        reach()
        return orders[id]?.takeIf { it.customer == customer }
    }

    /** The orders of [customer], those with [item] when given, and among [ids] when not empty. */
    @Synchronized
    fun all(customer: String?, item: String?, ids: List<Long>): List<OrderStructs.Order> {
        reach()
        return orders.filter { (id, order) ->
            order.customer == customer && (item == null || item in order.items) && (ids.isEmpty() || id in ids)
        }.values.toList()
    }

    /** Forgets the order of [customer] with [id], if there is one. */
    @Synchronized
    fun forget(id: Long, customer: String?) {
        reach()
        if (orders[id]?.customer == customer) orders.remove(id)
    }

    private fun reach() {
        if (outOfReach) throw OfflineException(null)
    }
}
