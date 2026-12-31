package br.com.wdc.store.api.purchase

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.Codecs
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.JsonCodec
import br.com.wdc.framework.api.JsonField
import br.com.wdc.framework.api.JsonRecord
import br.com.wdc.framework.api.answer
import br.com.wdc.framework.api.doc.ApiDoc
import kotlin.reflect.typeOf

/**
 * The caller buys the lines, in one transaction: the purchase and its items are recorded together, or nothing is.
 * Each item is priced at what its product costs when it is recorded. A checkout id the caller already bought with
 * answers that purchase, and buys nothing: that is how a checkout whose answer was lost is sent again.
 */
data class PurchaseCreate(val checkout: Checkout) : ApiAction<PurchaseCreate.Outcome> {
    override val contract get() = Contract

    /** @param purchaseId the purchase made, or the one the checkout id already made */
    data class Outcome(val purchaseId: Long, val timing: ApiTiming)

    /** A checkout: what to buy, under an id the client chose for this attempt. */
    @ApiDoc("A checkout: the lines to buy, under an id the client chose for this attempt")
    @JsonRecord
    data class Checkout(
        @ApiDoc(
            "The client's id of this checkout, 1 to 64 letters, digits, '-' or '_'; the same id is the same purchase",
            pattern = "^[A-Za-z0-9_-]{1,64}$",
        )
        @JsonField(required = true)
        val checkoutId: String,
        @ApiDoc("What to buy") val lines: List<PurchaseLine>,
    ) {
        companion object Codec : JsonCodec<Checkout> by PurchaseCreateCheckoutCodec {
            /** What a checkout id may be. */
            val ID = Regex("[A-Za-z0-9_-]{1,64}")
        }
    }

    /** A line of a purchase: a product and how many of it. The price is not sent: it is what the product costs then. */
    @ApiDoc(
        "A line of a purchase to record: a product and how many of it. The price is not sent: a product costs what it " +
            "costs when the purchase is recorded",
    )
    @JsonRecord(what = "a line of the checkout")
    data class PurchaseLine(
        @ApiDoc("The product") @JsonField(required = true) val productId: Long,
        @ApiDoc("How many, at least 1", minimum = "1") @JsonField(required = true) val quantity: Int,
    ) {
        companion object Codec : JsonCodec<PurchaseLine> by PurchaseCreatePurchaseLineCodec
    }

    companion object Contract : ActionContract<PurchaseCreate, Long, Outcome>(
        HttpMethod.POST, "/purchases", "purchase",
        "The caller buys the lines at what each product costs now; a checkout id already bought with answers that purchase",
        answer = answer(Codecs.LONG),
        errors = listOf(PurchaseStructs.Error.INVALID_ITEM, PurchaseStructs.Error.PRODUCT_NOT_FOUND),
    ) {
        private val checkout = body(Checkout, typeOf<Checkout>(), "The checkout: its id and the lines to buy")

        override fun write(request: ActionRequest, action: PurchaseCreate) = request.body(checkout, action.checkout)

        override fun read(request: ActionRequest) = PurchaseCreate(request.body(checkout))

        override fun outcome(reply: ApiReply<Long>) = Outcome(reply.body, reply.timing)
    }
}
