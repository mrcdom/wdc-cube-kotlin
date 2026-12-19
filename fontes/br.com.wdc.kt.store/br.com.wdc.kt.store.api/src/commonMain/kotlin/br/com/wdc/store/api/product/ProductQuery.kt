package br.com.wdc.store.api.product

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.ParamType
import br.com.wdc.framework.api.answer
import br.com.wdc.store.api.product.ProductStructs.ProductItem

/** One product, with its description; `product.NOT_FOUND` when there is none. */
data class ProductQuery(val productId: Long) : ApiAction<ProductQuery.Outcome> {
    override val contract get() = Contract

    data class Outcome(val product: ProductItem, val timing: ApiTiming)

    companion object Contract : ActionContract<ProductQuery, ProductItem, Outcome>(
        HttpMethod.GET, "/products/{productId}", "product", "One product, with its description",
        answer = answer(ProductItem), errors = listOf(ProductStructs.Error.NOT_FOUND),
    ) {
        private val productId = path("productId", ParamType.LONG, "The product")

        override fun write(request: ActionRequest, action: ProductQuery) {
            request[productId] = action.productId
        }

        override fun read(request: ActionRequest) = ProductQuery(request[productId])

        override fun outcome(reply: ApiReply<ProductItem>) = Outcome(reply.body, reply.timing)
    }
}
