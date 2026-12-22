package br.com.wdc.store.presentation.presenter.restricted.home.structs

import br.com.wdc.store.api.purchase.PurchasesPageQuery.PurchaseSummary
import br.com.wdc.framework.cube.ScopeValue
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput

/** A past purchase as the Home lists it. Equal by value: the same history loaded again is no change. */
data class PurchaseInfo(
    val id: Long = 0,
    val date: Long = 0,
    val total: Double = 0.0,
    val items: List<String> = emptyList(),
) : ScopeValue {

    override fun writeJson(json: ExtensibleObjectOutput) {
        json.beginObject()
        json.name("id").value(id)
        json.name("date").value(date)
        json.name("total").value(total)
        json.name("items").beginArray()
        for (item in items) json.value(item)
        json.endArray()
        json.endObject()
    }

    companion object {
        fun of(purchase: PurchaseSummary): PurchaseInfo = PurchaseInfo(
            id = purchase.id,
            date = purchase.purchasedAt,
            total = purchase.total,
            items = purchase.productNames,
        )
    }
}
