package br.com.wdc.store.presentation.presenter.restricted.receipt.structs

import br.com.wdc.store.api.purchase.ReceiptQuery.ReceiptLine
import br.com.wdc.framework.cube.ScopeValue
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput

/** A line of a receipt. Equal by value, as the receipt that holds it. */
data class ReceiptItem(
    val id: Long = 0,
    val description: String? = null,
    val value: Double = 0.0,
    val quantity: Int = 0,
) : ScopeValue {

    override fun writeJson(json: ExtensibleObjectOutput) {
        json.beginObject()
        json.name("id").value(id)
        description?.let { json.name("description").value(it) } // a null is left out, as in Java
        json.name("value").value(value)
        json.name("quantity").value(quantity.toLong())
        json.endObject()
    }

    companion object {
        fun of(line: ReceiptLine): ReceiptItem = ReceiptItem(
            id = line.id,
            description = line.productName,
            value = line.price,
            quantity = line.quantity,
        )
    }
}
