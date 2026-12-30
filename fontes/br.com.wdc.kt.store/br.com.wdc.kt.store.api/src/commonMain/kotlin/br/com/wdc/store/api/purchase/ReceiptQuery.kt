package br.com.wdc.store.api.purchase

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.JsonCodec
import br.com.wdc.framework.api.JsonField
import br.com.wdc.framework.api.JsonRecord
import br.com.wdc.framework.api.ParamType
import br.com.wdc.framework.api.answer
import br.com.wdc.framework.api.doc.ApiDoc

/** The receipt of one of the caller's purchases; `purchase.NOT_FOUND` for someone else's, as for one that does not exist. */
data class ReceiptQuery(val purchaseId: Long) : ApiAction<ReceiptQuery.Outcome> {
    override val contract get() = Contract

    data class Outcome(val receipt: Receipt, val timing: ApiTiming)

    /** The receipt of a purchase. */
    @ApiDoc("The receipt of a purchase of the signed-in user")
    @JsonRecord(what = "a receipt")
    data class Receipt(
        @ApiDoc("The purchase's id") val purchaseId: Long,
        @ApiDoc("When it was made, in milliseconds since the epoch (UTC)") val purchasedAt: Long,
        @ApiDoc("What it cost, in US dollars: the sum over its lines of price times quantity") val total: Double,
        @ApiDoc("Its lines, in the order they were recorded") val lines: List<ReceiptLine>,
    ) {
        companion object Codec : JsonCodec<Receipt> by ReceiptQueryReceiptCodec
    }

    /** A line of a receipt: what was bought, at what it cost then. */
    @ApiDoc("A line of a receipt: what was bought, at what it cost then")
    @JsonRecord(what = "a receipt line")
    data class ReceiptLine(
        @ApiDoc("The line's id") val id: Long,
        @ApiDoc("The product's name; absent when it has none") @JsonField(omitNull = true) val productName: String?,
        @ApiDoc("What one unit cost, in US dollars") val price: Double,
        @ApiDoc("How many units") val quantity: Int,
    ) {
        companion object Codec : JsonCodec<ReceiptLine> by ReceiptQueryReceiptLineCodec
    }

    companion object Contract : ActionContract<ReceiptQuery, Receipt, Outcome>(
        HttpMethod.GET, "/purchases/{purchaseId}/receipt", "purchase", "The receipt of one of the caller's purchases",
        answer = answer(Receipt), errors = listOf(PurchaseStructs.Error.NOT_FOUND),
    ) {
        private val purchaseId = path("purchaseId", ParamType.LONG, "The purchase")

        override fun write(request: ActionRequest, action: ReceiptQuery) {
            request[purchaseId] = action.purchaseId
        }

        override fun read(request: ActionRequest) = ReceiptQuery(request[purchaseId])

        override fun outcome(reply: ApiReply<Receipt>) = Outcome(reply.body, reply.timing)
    }
}
