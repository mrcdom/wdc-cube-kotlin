package br.com.wdc.framework.api.sample

import br.com.wdc.framework.api.ApiError
import br.com.wdc.framework.api.JsonCodec
import br.com.wdc.framework.api.JsonField
import br.com.wdc.framework.api.JsonRecord

/**
 * A small contract for the tests of the actions, of their server and of their REST routes: a shop's orders, one action
 * per file. What the actions share: the errors and the order.
 */
object OrderStructs {
    enum class Error(override val status: Int, override val message: String) : ApiError {
        EMPTY_ORDER(400, "An order needs an item"),
        SOLD_OUT(409, "Out of stock"),
        NOT_FOUND(404, "No such order"),
        ;

        override val subject: String get() = "order"
    }

    @JsonRecord(what = "an order")
    data class Order(val customer: String, @JsonField(required = true) val items: List<String>) {
        companion object Codec : JsonCodec<Order> by OrderStructsOrderCodec
    }
}
