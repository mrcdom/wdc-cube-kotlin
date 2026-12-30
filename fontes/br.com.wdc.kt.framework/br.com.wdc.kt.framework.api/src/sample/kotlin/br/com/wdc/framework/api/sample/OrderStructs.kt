package br.com.wdc.framework.api.sample

import br.com.wdc.framework.api.ApiError
import br.com.wdc.framework.api.Codecs
import br.com.wdc.framework.api.JsonCodec
import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput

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
