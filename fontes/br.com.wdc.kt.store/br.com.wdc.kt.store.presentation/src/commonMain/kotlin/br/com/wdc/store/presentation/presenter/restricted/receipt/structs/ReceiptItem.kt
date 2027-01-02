package br.com.wdc.store.presentation.presenter.restricted.receipt.structs

import br.com.wdc.store.api.purchase.ReceiptQuery.ReceiptLine
import br.com.wdc.framework.cube.ScopeStruct
import br.com.wdc.framework.cube.ScopeValue
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput

/** A line of a receipt. Equal by value, as the receipt that holds it. */
@ScopeStruct
data class ReceiptItem(
    val id: Long = 0,
    val description: String? = null,
    val value: Double = 0.0,
    val quantity: Int = 0,
) : ScopeValue {

    override fun writeJson(json: ExtensibleObjectOutput) = ReceiptItemJson.write(json, this)

    companion object {
        fun of(line: ReceiptLine): ReceiptItem = ReceiptItem(
            id = line.id,
            description = line.productName,
            value = line.price,
            quantity = line.quantity,
        )
    }
}
