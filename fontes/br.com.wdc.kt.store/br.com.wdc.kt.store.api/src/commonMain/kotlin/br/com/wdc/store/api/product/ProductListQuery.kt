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
import br.com.wdc.store.api.StoreApi
import br.com.wdc.store.api.product.ProductStructs.ProductItem

/** The products by name, without their descriptions: at most [limit], and never more than [StoreApi.MAX_ROWS]. */
data class ProductListQuery(val limit: Int? = null) : ApiAction<ProductListQuery.Outcome> {
    override val contract get() = Contract

    /** @param products the products, by name */
    data class Outcome(val products: List<ProductItem>, val timing: ApiTiming)

    companion object Contract : ActionContract<ProductListQuery, List<ProductItem>, Outcome>(
        HttpMethod.GET, "/products", "product", "The products by name, without their descriptions",
        answer = answer(Codecs.listOf(ProductItem)),
    ) {
        private val limit = query("limit", ParamType.INT, "At most this many, 1 to ${StoreApi.MAX_ROWS}; ${StoreApi.MAX_ROWS} when absent")
            .atLeast(1).atMost(StoreApi.MAX_ROWS)

        override fun write(request: ActionRequest, action: ProductListQuery) {
            request[limit] = action.limit
        }

        override fun read(request: ActionRequest) = ProductListQuery(request[limit])

        override fun outcome(reply: ApiReply<List<ProductItem>>) = Outcome(reply.body, reply.timing)
    }
}
