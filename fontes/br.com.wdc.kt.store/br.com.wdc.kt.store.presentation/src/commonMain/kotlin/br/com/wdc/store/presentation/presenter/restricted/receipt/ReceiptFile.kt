package br.com.wdc.store.presentation.presenter.restricted.receipt

import br.com.wdc.framework.cube.Download
import br.com.wdc.store.i18n.Messages
import br.com.wdc.store.i18n.receiptDate
import br.com.wdc.store.i18n.receiptFileTitle
import br.com.wdc.store.i18n.receiptItem
import br.com.wdc.store.i18n.receiptPrice
import br.com.wdc.store.i18n.receiptQuantity
import br.com.wdc.store.i18n.receiptTotal
import br.com.wdc.store.presentation.presenter.restricted.receipt.structs.ReceiptForm
import br.com.wdc.store.presentation.util.priceText
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** A receipt as a text file, in the user's language: a line per item, and the total; prices in US dollars. */
internal object ReceiptFile {

    fun of(receipt: ReceiptForm, language: String?): Download {
        val texts = Messages.of(language)
        val id = receipt.purchaseId ?: 0
        val out = StringBuilder()
        out.append(texts.receiptFileTitle(id)).append('\n')
        receipt.date?.let { date ->
            // the day of the purchase as the receipt on screen tells it: in UTC
            val day = Instant.fromEpochMilliseconds(date).toLocalDateTime(TimeZone.UTC).date.toString()
            out.append(texts.receiptDate()).append(' ').append(texts.dateText(day)).append('\n')
        }
        out.append('\n')
            .append(row(texts.receiptItem(), texts.receiptQuantity(), texts.receiptPrice()))
        for (item in receipt.items) {
            out.append(row(item.description.orEmpty(), item.quantity.toString(), priceText(item.value)))
        }
        out.append('\n')
            .append(texts.receiptTotal()).append(' ').append(priceText(receipt.total ?: 0.0)).append('\n')
        return Download.of("receipt-$id.txt", "text/plain; charset=utf-8", out.toString().encodeToByteArray())
    }

    /** A line of the table: the item left-aligned in 40 columns, the quantity in 6 and the price in 14, right-aligned. */
    private fun row(item: String, quantity: String, price: String) =
        item.padEnd(40) + ' ' + quantity.padStart(6) + ' ' + price.padStart(14) + '\n'
}
