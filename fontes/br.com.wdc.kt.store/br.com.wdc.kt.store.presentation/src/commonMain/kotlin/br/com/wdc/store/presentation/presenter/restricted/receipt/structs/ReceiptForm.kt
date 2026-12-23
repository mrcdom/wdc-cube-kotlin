package br.com.wdc.store.presentation.presenter.restricted.receipt.structs

import br.com.wdc.store.api.purchase.ReceiptQuery.Receipt
import br.com.wdc.framework.cube.ScopeValue
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput

/** A receipt as its screen shows it. Equal by value: the same receipt loaded again is no change. */
data class ReceiptForm(
    /** The purchase this is the receipt of: kept with it in the scope, so a navigation undone gives both back. */
    val purchaseId: Long? = null,
    val date: Long? = null,
    val items: List<ReceiptItem> = emptyList(),
    val total: Double? = null,
) : ScopeValue {

    override fun writeJson(json: ExtensibleObjectOutput) {
        json.beginObject()
        purchaseId?.let { json.name("purchaseId").value(it) }
        date?.let { json.name("date").value(it) }
        total?.let { json.name("total").value(it) }
        json.name("items").beginArray()
        for (item in items) item.writeJson(json)
        json.endArray()
        json.endObject()
    }

    companion object {
        fun of(receipt: Receipt): ReceiptForm = ReceiptForm(
            purchaseId = receipt.purchaseId,
            date = receipt.purchasedAt,
            items = receipt.lines.map(ReceiptItem::of),
            total = receipt.total,
        )
    }
}
