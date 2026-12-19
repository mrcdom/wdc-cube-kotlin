package br.com.wdc.store.domain.action

import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.domain.action.ActionCodec
import br.com.wdc.framework.domain.doc.ApiDoc

/** Which page of a list, and how many rows a page has. */
@ApiDoc("Which page of a list, and how many rows a page has")
data class PageRequest(
    @ApiDoc("The page, from 0") val page: Int,
    @ApiDoc("The rows of a page, from 1 to 1000") val pageSize: Int,
) {
    companion object Codec : ActionCodec<PageRequest> {
        override fun write(out: ExtensibleObjectOutput, value: PageRequest) {
            out.beginObject()
            out.name("page").value(value.page.toLong())
            out.name("pageSize").value(value.pageSize.toLong())
            out.endObject()
        }

        override fun read(input: ExtensibleObjectInput): PageRequest {
            val fields = CodecFields(input, "a page request")
            return PageRequest(fields.int("page"), fields.int("pageSize"))
        }
    }
}

/** One purchase in the statement of its buyer. */
@ApiDoc("One purchase in the statement of its buyer")
data class PurchaseSummary(
    @ApiDoc("The purchase's id") val id: Long,
    @ApiDoc("When it was made, in milliseconds since 1970-01-01T00:00:00Z") val purchasedAt: Long,
    @ApiDoc("What it cost, in dollars: each item's price times its quantity") val total: Double,
    @ApiDoc("The names of the products bought") val productNames: List<String>,
) {
    companion object Codec : ActionCodec<PurchaseSummary> {
        private val names = ActionCodec.list(ActionCodec.string)

        override fun write(out: ExtensibleObjectOutput, value: PurchaseSummary) {
            out.beginObject()
            out.name("id").value(value.id)
            out.name("purchasedAt").value(value.purchasedAt)
            out.name("total").value(value.total)
            out.name("productNames")
            names.write(out, value.productNames)
            out.endObject()
        }

        override fun read(input: ExtensibleObjectInput): PurchaseSummary {
            val fields = CodecFields(input, "a purchase summary", mapOf("productNames" to names))
            return PurchaseSummary(
                fields.long("id"),
                fields.long("purchasedAt"),
                fields.double("total"),
                fields.nested("productNames"),
            )
        }
    }
}

/** One page of the buyer's statement, from the most recent purchase to the oldest. */
@ApiDoc("One page of the buyer's statement, from the most recent purchase to the oldest")
data class PurchasePage(
    @ApiDoc("The purchases of the page") val items: List<PurchaseSummary>,
    @ApiDoc("The page, from 0") val page: Int,
    @ApiDoc("How many pages the statement has") val totalPages: Int,
    @ApiDoc("How many purchases the statement has, on every page") val totalItems: Int,
) {
    companion object Codec : ActionCodec<PurchasePage> {
        private val summaries = ActionCodec.list(PurchaseSummary)

        override fun write(out: ExtensibleObjectOutput, value: PurchasePage) {
            out.beginObject()
            out.name("items")
            summaries.write(out, value.items)
            out.name("page").value(value.page.toLong())
            out.name("totalPages").value(value.totalPages.toLong())
            out.name("totalItems").value(value.totalItems.toLong())
            out.endObject()
        }

        override fun read(input: ExtensibleObjectInput): PurchasePage {
            val fields = CodecFields(input, "a page of purchases", mapOf("items" to summaries))
            return PurchasePage(
                fields.nested("items"),
                fields.int("page"),
                fields.int("totalPages"),
                fields.int("totalItems"),
            )
        }
    }
}

/** One line of a receipt: a product bought, at the price it had then. */
@ApiDoc("One line of a receipt: a product bought, at the price it had then")
data class ReceiptLine(
    @ApiDoc("The purchase item's id") val id: Long,
    @ApiDoc("The product's name") val productName: String?,
    @ApiDoc("What one unit cost when it was bought, in dollars") val price: Double,
    @ApiDoc("How many units") val quantity: Int,
) {
    companion object Codec : ActionCodec<ReceiptLine> {
        override fun write(out: ExtensibleObjectOutput, value: ReceiptLine) {
            out.beginObject()
            out.name("id").value(value.id)
            if (value.productName != null) out.name("productName").value(value.productName)
            out.name("price").value(value.price)
            out.name("quantity").value(value.quantity.toLong())
            out.endObject()
        }

        override fun read(input: ExtensibleObjectInput): ReceiptLine {
            val fields = CodecFields(input, "a receipt line")
            return ReceiptLine(
                fields.long("id"),
                fields.stringOrNull("productName"),
                fields.double("price"),
                fields.int("quantity"),
            )
        }
    }
}

/** The receipt of one purchase. */
@ApiDoc("The receipt of one purchase")
data class Receipt(
    @ApiDoc("The purchase's id") val purchaseId: Long,
    @ApiDoc("When it was made, in milliseconds since 1970-01-01T00:00:00Z") val purchasedAt: Long,
    @ApiDoc("What it cost, in dollars: each line's price times its quantity") val total: Double,
    @ApiDoc("What was bought, by item id") val lines: List<ReceiptLine>,
) {
    companion object Codec : ActionCodec<Receipt> {
        private val receiptLines = ActionCodec.list(ReceiptLine)

        override fun write(out: ExtensibleObjectOutput, value: Receipt) {
            out.beginObject()
            out.name("purchaseId").value(value.purchaseId)
            out.name("purchasedAt").value(value.purchasedAt)
            out.name("total").value(value.total)
            out.name("lines")
            receiptLines.write(out, value.lines)
            out.endObject()
        }

        override fun read(input: ExtensibleObjectInput): Receipt {
            val fields = CodecFields(input, "a receipt", mapOf("lines" to receiptLines))
            return Receipt(
                fields.long("purchaseId"),
                fields.long("purchasedAt"),
                fields.double("total"),
                fields.nested("lines"),
            )
        }
    }
}

/** One line of a checkout: a product and how many units of it. The price is the product's when it is recorded. */
@ApiDoc("One line of a checkout: a product and how many units; the price is the product's when it is recorded")
data class CheckoutLine(
    @ApiDoc("The product's id") val productId: Long,
    @ApiDoc("How many units, at least 1") val quantity: Int,
) {
    companion object Codec : ActionCodec<CheckoutLine> {
        override fun write(out: ExtensibleObjectOutput, value: CheckoutLine) {
            out.beginObject()
            out.name("productId").value(value.productId)
            out.name("quantity").value(value.quantity.toLong())
            out.endObject()
        }

        override fun read(input: ExtensibleObjectInput): CheckoutLine {
            val fields = CodecFields(input, "a checkout line")
            return CheckoutLine(fields.long("productId"), fields.int("quantity"))
        }
    }
}

/**
 * A checkout: what to buy, under an id the client chose for this attempt. The client sends the same id again when it
 * does not know whether the first one went through (its answer was lost): the server then answers the purchase it
 * already made, instead of making another.
 */
@ApiDoc("A checkout: the lines to buy, under an id the client chose for this attempt")
data class Checkout(
    @ApiDoc("The client's id of this checkout, 1 to 64 letters, digits, '-' or '_'; the same id is the same purchase")
    val checkoutId: String,
    @ApiDoc("What to buy") val lines: List<CheckoutLine>,
) {
    companion object Codec : ActionCodec<Checkout> {
        private val checkoutLines = ActionCodec.list(CheckoutLine)

        /** What a checkout id may be. */
        val ID = Regex("[A-Za-z0-9_-]{1,64}")

        override fun write(out: ExtensibleObjectOutput, value: Checkout) {
            out.beginObject()
            out.name("checkoutId").value(value.checkoutId)
            out.name("lines")
            checkoutLines.write(out, value.lines)
            out.endObject()
        }

        override fun read(input: ExtensibleObjectInput): Checkout {
            val fields = CodecFields(input, "a checkout", mapOf("lines" to checkoutLines))
            return Checkout(fields.string("checkoutId"), fields.nested("lines"))
        }
    }
}
