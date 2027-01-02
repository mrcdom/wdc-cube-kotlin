package br.com.wdc.store.api.product

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.Codecs
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.JsonCodec
import br.com.wdc.framework.api.JsonRecord
import br.com.wdc.framework.api.ParamType
import br.com.wdc.framework.api.answer
import br.com.wdc.framework.api.doc.ApiDoc
import br.com.wdc.store.api.StoreApi

/**
 * What the products cost now, for a cart to check its total before it buys: a product that is not there left the
 * catalog. At most [StoreApi.MAX_ROWS] at once.
 */
data class ProductPricesQuery(val productIds: List<Long>) : ApiAction<ProductPricesQuery.Outcome> {
    override val contract get() = Contract

    /** @param prices one per product that exists */
    data class Outcome(val prices: List<ProductPrice>, val timing: ApiTiming)

    /** What one product costs now. */
    @ApiDoc("What one product costs now")
    @JsonRecord(what = "a product's price")
    data class ProductPrice(
        @ApiDoc("The product") val productId: Long,
        @ApiDoc("What one unit costs now, in US dollars") val price: Double,
    ) {
        companion object Codec : JsonCodec<ProductPrice> by ProductPricesQueryProductPriceCodec
    }

    companion object Contract : ActionContract<ProductPricesQuery, List<ProductPrice>, Outcome>(
        HttpMethod.GET, "/products/prices", "product", "What the products cost now; a product that is not there left the catalog",
        answer = answer(Codecs.listOf(ProductPrice)),
    ) {
        private val productIds = queryList("productId", ParamType.LONG, "The products, once each: ?productId=1&productId=2")

        override fun write(request: ActionRequest, action: ProductPricesQuery) {
            request[productIds] = action.productIds
        }

        override fun read(request: ActionRequest) = ProductPricesQuery(request[productIds])

        override fun outcome(reply: ApiReply<List<ProductPrice>>) = Outcome(reply.body, reply.timing)
    }
}
