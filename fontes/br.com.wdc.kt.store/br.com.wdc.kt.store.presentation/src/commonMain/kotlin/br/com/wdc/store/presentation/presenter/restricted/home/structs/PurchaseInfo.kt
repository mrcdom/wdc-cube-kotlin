package br.com.wdc.store.presentation.presenter.restricted.home.structs

import br.com.wdc.store.api.purchase.PurchasesPageQuery.PurchaseSummary
import br.com.wdc.framework.cube.ScopeValue
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput

class PurchaseInfo : ScopeValue {

    var id: Long = 0
    var date: Long = 0
    var total: Double = 0.0
    var items: List<String> = emptyList()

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
        fun of(purchase: PurchaseSummary): PurchaseInfo = PurchaseInfo().also {
            it.id = purchase.id
            it.date = purchase.purchasedAt
            it.total = purchase.total
            it.items = purchase.productNames
        }
    }
}
