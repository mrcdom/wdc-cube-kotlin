package br.com.wdc.store.presentation.presenter.restricted.home.structs

import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria
import br.com.wdc.store.domain.purchase.PurchaseRepository
import br.com.wdc.framework.cube.ScopeValue
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.purchase.Purchase
import br.com.wdc.store.domain.purchaseitem.PurchaseItem
import br.com.wdc.framework.domain.projection.ProjectionValues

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
        fun projectionWithItems(): Purchase {
            val pv = ProjectionValues

            val prdPrj = Product()
            prdPrj.name = pv.str

            val itemPrj = PurchaseItem()
            itemPrj.price = pv.f64
            itemPrj.amount = pv.i32
            itemPrj.product = prdPrj

            val prj = Purchase()
            prj.id = pv.i64
            prj.buyDate = pv.instant
            prj.items = pv.singletonList(itemPrj, PurchaseItemCriteria(), limit = PurchaseRepository.MAX_ITEMS)

            return prj
        }

        fun create(src: Purchase?): PurchaseInfo? {
            if (src == null) return null

            val pv = ProjectionValues

            val tgt = PurchaseInfo()
            tgt.id = src.id ?: -1L

            tgt.date = src.buyDate?.toEpochMilliseconds() ?: 115754400000L
            val itemsList = mutableListOf<String>()

            var total = 0.0
            for (item in src.items ?: emptyList()) {
                val price = item.price ?: 0.0
                val amount = item.amount ?: 0
                total += price * amount

                if (item.product != null && !item.product!!.name.isNullOrBlank()) {
                    itemsList.add(item.product!!.name!!)
                }
            }

            tgt.total = total
            tgt.items = itemsList

            return tgt
        }
    }
}
