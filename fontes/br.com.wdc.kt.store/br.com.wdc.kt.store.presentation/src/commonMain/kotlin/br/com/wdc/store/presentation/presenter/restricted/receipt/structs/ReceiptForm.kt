package br.com.wdc.store.presentation.presenter.restricted.receipt.structs

import br.com.wdc.store.api.purchase.ReceiptQuery.Receipt
import br.com.wdc.framework.cube.ScopeValue
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput

class ReceiptForm : ScopeValue {

    /** The purchase this is the receipt of: kept with it in the scope, so a navigation undone gives both back. */
    var purchaseId: Long? = null
    var date: Long? = null
    var items: MutableList<ReceiptItem> = mutableListOf()
    var total: Double? = null

    override fun writeJson(json: ExtensibleObjectOutput) {
        json.beginObject()
        date?.let { json.name("date").value(it) }
        total?.let { json.name("total").value(it) }
        json.name("items").beginArray()
        for (item in items) item.writeJson(json)
        json.endArray()
        json.endObject()
    }

    companion object {
        fun of(receipt: Receipt): ReceiptForm = ReceiptForm().also {
            it.purchaseId = receipt.purchaseId
            it.date = receipt.purchasedAt
            it.total = receipt.total
            it.items = receipt.lines.mapTo(mutableListOf(), ReceiptItem::of)
        }
    }
}
