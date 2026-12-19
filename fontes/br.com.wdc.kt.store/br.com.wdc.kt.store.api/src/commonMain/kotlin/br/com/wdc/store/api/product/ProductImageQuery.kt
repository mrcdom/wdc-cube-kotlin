package br.com.wdc.store.api.product

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.Codecs
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.ParamType
import br.com.wdc.framework.api.answer

/** A product's image, as its bytes; public, as an image a page shows is. `product.NOT_FOUND` when it has none. */
data class ProductImageQuery(val productId: Long) : ApiAction<ProductImageQuery.Outcome> {
    override val contract get() = Contract

    class Outcome(val image: ByteArray, val timing: ApiTiming)

    companion object Contract : ActionContract<ProductImageQuery, ByteArray, Outcome>(
        HttpMethod.GET, "/products/{productId}/image", "product", "A product's image",
        answer = answer(Codecs.BYTES), errors = listOf(ProductStructs.Error.NOT_FOUND), public = true,
    ) {
        private val productId = path("productId", ParamType.LONG, "The product")

        override fun write(request: ActionRequest, action: ProductImageQuery) {
            request[productId] = action.productId
        }

        override fun read(request: ActionRequest) = ProductImageQuery(request[productId])

        override fun outcome(reply: ApiReply<ByteArray>) = Outcome(reply.body, reply.timing)
    }
}
