package br.com.wdc.store.api.purchase

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.Codecs
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.JsonCodec
import br.com.wdc.framework.api.ParamType
import br.com.wdc.framework.api.answer
import br.com.wdc.framework.api.doc.ApiDoc
import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.store.api.CodecFields

/** The receipt of one of the caller's purchases; `purchase.NOT_FOUND` for someone else's, as for one that does not exist. */
data class ReceiptQuery(val purchaseId: Long) : ApiAction<ReceiptQuery.Outcome> {
    override val contract get() = Contract

    data class Outcome(val receipt: Receipt, val timing: ApiTiming)

    /** The receipt of a purchase. */
    @ApiDoc("The receipt of a purchase of the signed-in user")
    data class Receipt(
        @ApiDoc("The purchase's id") val purchaseId: Long,
        @ApiDoc("When it was made, in milliseconds since the epoch (UTC)") val purchasedAt: Long,
        @ApiDoc("What it cost, in US dollars: the sum over its lines of price times quantity") val total: Double,
        @ApiDoc("Its lines, in the order they were recorded") val lines: List<ReceiptLine>,
    ) {
        companion object Codec : JsonCodec<Receipt> {
            private val lineList = Codecs.listOf(ReceiptLine)

            override fun write(out: ExtensibleObjectOutput, value: Receipt) {
                out.beginObject()
                out.name("purchaseId").value(value.purchaseId)
                out.name("purchasedAt").value(value.purchasedAt)
                out.name("total").value(value.total)
                out.name("lines")
                lineList.write(out, value.lines)
                out.endObject()
            }

            override fun read(input: ExtensibleObjectInput): Receipt {
                val fields = CodecFields(input, "a receipt", mapOf("lines" to lineList))
                return Receipt(fields.long("purchaseId"), fields.long("purchasedAt"), fields.double("total"), fields.nested("lines"))
            }
        }
    }

    /** A line of a receipt: what was bought, at what it cost then. */
    @ApiDoc("A line of a receipt: what was bought, at what it cost then")
    data class ReceiptLine(
        @ApiDoc("The line's id") val id: Long,
        @ApiDoc("The product's name; absent when the product is gone") val productName: String?,
        @ApiDoc("What one unit cost, in US dollars") val price: Double,
        @ApiDoc("How many units") val quantity: Int,
    ) {
        companion object Codec : JsonCodec<ReceiptLine> {
            override fun write(out: ExtensibleObjectOutput, value: ReceiptLine) {
                out.beginObject()
                out.name("id").value(value.id)
                if (value.productName != null) out.name("productName").value(value.productName)
                out.name("price").value(value.price)
                out.name("quantity").value(value.quantity)
                out.endObject()
            }

            override fun read(input: ExtensibleObjectInput): ReceiptLine {
                val fields = CodecFields(input, "a receipt line")
                return ReceiptLine(fields.long("id"), fields.stringOrNull("productName"), fields.double("price"), fields.int("quantity"))
            }
        }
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
