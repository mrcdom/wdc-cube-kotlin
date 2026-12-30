package br.com.wdc.store.domain.purchaseitem

import br.com.wdc.framework.commons.util.AtomicRef
import br.com.wdc.framework.domain.projection.PV
import br.com.wdc.framework.domain.repository.Repository
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.purchase.Purchase

interface PurchaseItemRepository : Repository<PurchaseItem, PurchaseItemCriteria, Long> {

    /** The item and the purchase and product ids. */
    override fun ownFieldsProjection(): PurchaseItem {
        return PurchaseItem().apply {
            id = PV.i64
            amount = PV.i32
            price = PV.f64
            purchase = Purchase().apply { id = PV.i64 }
            product = Product().apply { id = PV.i64 }
        }
    }

    override suspend fun fetchById(id: Long, projection: PurchaseItem?): PurchaseItem? =
        fetch(PurchaseItemCriteria().withPurchaseItemId(id).withProjection(projection ?: ownFieldsProjection()), 0, 1).firstOrNull()

    companion object {
        val BEAN = AtomicRef<PurchaseItemRepository>()
    }
}
