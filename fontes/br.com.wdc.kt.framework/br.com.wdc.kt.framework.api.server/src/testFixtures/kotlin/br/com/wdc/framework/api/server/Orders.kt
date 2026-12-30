package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.ActionAnswer
import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiError
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.Codecs
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.JsonCodec
import br.com.wdc.framework.api.ParamType
import br.com.wdc.framework.api.answer
import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import kotlin.reflect.typeOf

/** A small contract for the tests of the actions' server and of its REST routes: a shop's orders. */
object OrderStructs {
    enum class Error(override val status: Int, override val message: String) : ApiError {
        EMPTY_ORDER(400, "An order needs an item"),
        SOLD_OUT(409, "Out of stock"),
        NOT_FOUND(404, "No such order"),
        ;

        override val subject: String get() = "order"
    }

    data class Order(val customer: String, val items: List<String>) {
        companion object Codec : JsonCodec<Order> {
            private val items = Codecs.listOf(Codecs.STRING)

            override fun write(out: ExtensibleObjectOutput, value: Order) {
                out.beginObject()
                out.name("customer").value(value.customer)
                out.name("items")
                items.write(out, value.items)
                out.endObject()
            }

            override fun read(input: ExtensibleObjectInput): Order {
                var customer: String? = null
                var list: List<String>? = null
                input.beginObject()
                while (input.hasNext()) {
                    when (input.nextName()) {
                        "customer" -> customer = input.nextString()
                        "items" -> list = items.read(input)
                        else -> input.skipValue()
                    }
                }
                input.endObject()
                return Order(
                    customer = customer ?: throw IllegalArgumentException("customer"),
                    items = list ?: throw IllegalArgumentException("items"),
                )
            }
        }
    }
}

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

class CatalogQuery : ApiAction<CatalogQuery.Outcome> {
    override val contract get() = Contract

    data class Outcome(val items: List<String>, val timing: ApiTiming)

    companion object Contract : ActionContract<CatalogQuery, List<String>, Outcome>(
        HttpMethod.GET, "/catalog", "catalog", "What the shop sells",
        answer = answer(Codecs.listOf(Codecs.STRING)), public = true,
    ) {
        override fun write(request: ActionRequest, action: CatalogQuery) {}
        override fun read(request: ActionRequest) = CatalogQuery()
        override fun outcome(reply: ApiReply<List<String>>) = Outcome(reply.body, reply.timing)
    }
}

class LogoQuery : ApiAction<LogoQuery.Outcome> {
    override val contract get() = Contract

    class Outcome(val image: ByteArray, val timing: ApiTiming)

    companion object Contract : ActionContract<LogoQuery, ByteArray, Outcome>(
        HttpMethod.GET, "/logo", "catalog", "The shop's logo", answer = answer(Codecs.BYTES), public = true,
    ) {
        override fun write(request: ActionRequest, action: LogoQuery) {}
        override fun read(request: ActionRequest) = LogoQuery()
        override fun outcome(reply: ApiReply<ByteArray>) = Outcome(reply.body, reply.timing)
    }
}

val ORDER_CONTRACTS: List<ActionContract<*, *, *>> =
    listOf(
        PlaceOrder.Contract,
        OrderQuery.Contract,
        OrdersQuery.Contract,
        OrderForget.Contract,
        CatalogQuery.Contract,
        LogoQuery.Contract,
    )
