package br.com.wdc.store.api.product

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.JsonCodec
import br.com.wdc.framework.api.ParamType
import br.com.wdc.framework.api.answer
import br.com.wdc.framework.api.doc.ApiDoc
import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.api.CodecFields
import br.com.wdc.store.api.product.ProductStructs.ProductItem
import kotlin.reflect.typeOf

/**
 * Changes the price of a product. Only a user holding one of [ROLES] may: anyone else is refused with
 * `api.FORBIDDEN`, before anything is read, so a product that does not exist is a refusal too.
 */
data class ProductPriceUpdate(val productId: Long, val price: Double) : ApiAction<ProductPriceUpdate.Outcome> {
    override val contract get() = Contract

    /** @param product the product, with its new price */
    data class Outcome(val product: ProductItem, val timing: ApiTiming)

    /** A product's new price. */
    @ApiDoc("A product's new price")
    data class NewPrice(
        @ApiDoc("In US dollars: more than zero, at most 1000000, in whole cents", minimum = "0.01", maximum = "1000000")
        val price: Double,
    ) {
        companion object Codec : JsonCodec<NewPrice> {
            override fun write(out: ExtensibleObjectOutput, value: NewPrice) {
                out.beginObject()
                out.name("price").value(value.price)
                out.endObject()
            }

            override fun read(input: ExtensibleObjectInput): NewPrice = NewPrice(CodecFields(input, "a new price").double("price"))
        }
    }

    companion object Contract : ActionContract<ProductPriceUpdate, ProductItem, Outcome>(
        HttpMethod.PUT, "/products/{productId}/price", "product", "Changes the price of a product (roles ADMIN or MANAGER)",
        answer = answer(ProductItem),
        errors = listOf(Api.Error.FORBIDDEN, ProductStructs.Error.NOT_FOUND, ProductStructs.Error.INVALID_PRICE),
    ) {
        /** The roles that may change a price: a user holding any of them may. */
        val ROLES: Set<String> = setOf("ADMIN", "MANAGER")

        /** The highest price a product may have, in dollars. */
        const val MAX_PRICE: Double = 1_000_000.0

        private val productId = path("productId", ParamType.LONG, "The product")
        private val newPrice = body(NewPrice, typeOf<NewPrice>(), "The new price")

        override fun write(request: ActionRequest, action: ProductPriceUpdate) {
            request[productId] = action.productId
            request.body(newPrice, NewPrice(action.price))
        }

        override fun read(request: ActionRequest) = ProductPriceUpdate(request[productId], request.body(newPrice).price)

        override fun outcome(reply: ApiReply<ProductItem>) = Outcome(reply.body, reply.timing)

        /** Whether [price] may be a product's: more than zero, at most [MAX_PRICE], in whole cents. */
        fun isValid(price: Double): Boolean {
            if (!price.isFinite() || price <= 0.0 || price > MAX_PRICE) return false
            // whole cents exactly: the price is the double nearest to some number of cents over 100, which is the
            // double a text such as "0.29" reads as, and no fraction of a cent is let through by a tolerance
            return kotlin.math.round(price * 100) / 100 == price
        }
    }
}
