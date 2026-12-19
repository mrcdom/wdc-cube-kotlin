package br.com.wdc.store.presentation.presenter.restricted.receipt.structs

import br.com.wdc.store.api.purchase.ReceiptQuery.ReceiptLine
import br.com.wdc.framework.cube.ScopeValue
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput

class ReceiptItem : ScopeValue {

    var id: Long = 0
    var description: String? = null
    var value: Double = 0.0
    var quantity: Int = 0

    override fun writeJson(json: ExtensibleObjectOutput) {
        json.beginObject()
        json.name("description").value(description)
        json.name("value").value(value)
        json.name("quantity").value(quantity.toLong())
        json.endObject()
    }

    companion object {
        fun of(line: ReceiptLine): ReceiptItem = ReceiptItem().also {
            it.id = line.id
            it.description = line.productName
            it.value = line.price
            it.quantity = line.quantity
        }
    }
}
