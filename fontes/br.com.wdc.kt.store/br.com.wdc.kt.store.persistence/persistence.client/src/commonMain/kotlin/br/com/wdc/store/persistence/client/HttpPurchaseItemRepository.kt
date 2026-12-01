package br.com.wdc.store.persistence.client

import br.com.wdc.framework.domain.codec.ModelCodec
import br.com.wdc.store.domain.purchase.Purchase
import br.com.wdc.store.domain.purchaseitem.PurchaseItem
import br.com.wdc.store.domain.purchaseitem.PurchaseItemCodec
import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria
import br.com.wdc.store.domain.purchaseitem.PurchaseItemRepository

class HttpPurchaseItemRepository(
    transport: HttpTransport,
    codec: ModelCodec<PurchaseItem, PurchaseItemCriteria> = PurchaseItemCodec(),
) : HttpRepository<PurchaseItem, PurchaseItemCriteria, Long>(transport, codec, "/api/repo/purchase-item"), PurchaseItemRepository {

    /**
     * The item's purchase is written by its key: the codec sends a purchase that carries more (as one read with its
     * fields) nested, and the API refuses a written relation with fields. The caller's bean keeps its purchase.
     */
    override suspend fun insert(bean: PurchaseItem, projection: PurchaseItem?): Boolean {
        val purchase = bean.purchase ?: return super.insert(bean, projection)
        val key = purchase.id ?: return super.insert(bean, projection)
        bean.purchase = Purchase().apply { id = key }
        try {
            return super.insert(bean, projection)
        } finally {
            bean.purchase = purchase
        }
    }

    override fun fill(target: PurchaseItem, stored: PurchaseItem) = fillPurchaseItem(target, stored)
}

internal fun fillPurchaseItem(target: PurchaseItem, stored: PurchaseItem) {
    stored.id?.let { target.id = it }
    stored.amount?.let { target.amount = it }
    stored.price?.let { target.price = it }
    if (target.purchase?.id == null) stored.purchase?.let { target.purchase = it }
    if (target.product?.id == null) stored.product?.let { target.product = it }
}
