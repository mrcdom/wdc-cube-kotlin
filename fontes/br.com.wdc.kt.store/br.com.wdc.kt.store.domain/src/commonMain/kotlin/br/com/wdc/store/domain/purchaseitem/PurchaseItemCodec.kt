package br.com.wdc.store.domain.purchaseitem

import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.commons.serialization.InputCoerceUtils
import br.com.wdc.framework.commons.serialization.SerializationToken
import br.com.wdc.framework.domain.codec.EntityGraph
import br.com.wdc.framework.domain.codec.ModelCodec
import br.com.wdc.framework.domain.codec.ref
import br.com.wdc.framework.domain.criteria.CriterionCodec
import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.product.ProductCodec
import br.com.wdc.store.domain.purchase.Purchase
import br.com.wdc.store.domain.purchase.PurchaseCodec

/**
 * How [PurchaseItem] and [PurchaseItemCriteria] travel — the same codec on client and server.
 *
 * The item's purchase travels by its key (`purchaseId`, rebuilt as a stub on the other side) when that is all it
 * carries; with more — a projection asking for its fields, or the row read with them — it goes nested (`purchase`),
 * as the product does, so the same query answers the same in-process and through REST.
 */
class PurchaseItemCodec : ModelCodec<PurchaseItem, PurchaseItemCriteria> {

    private val productCodec = ProductCodec()

    /** Made when first used: [PurchaseCodec] holds an item codec, and an eager field on each side would never end. */
    private val purchaseCodec by lazy { PurchaseCodec() }

    override fun writeEntity(out: ExtensibleObjectOutput, entity: PurchaseItem, graph: EntityGraph) {
        out.beginObject()
        entity.id?.let { out.name("id").value(it) }
        if (graph.track(entity)) {
            entity.amount?.let { out.name("amount").value(it.toLong()) }
            entity.price?.let { out.name("price").value(it) }
            entity.product?.let {
                out.name("product")
                productCodec.writeEntity(out, it, graph)
            }
            entity.purchase?.let { purchase ->
                if (carriesMoreThanItsKey(purchase)) {
                    out.name("purchase")
                    purchaseCodec.writeEntity(out, purchase, graph)
                } else {
                    purchase.id?.let { out.name("purchaseId").value(it) }
                }
            }
        }
        out.endObject()
    }

    private fun carriesMoreThanItsKey(purchase: Purchase): Boolean =
        purchase.buyDate != null || purchase.user != null || purchase.items != null

    override fun writeEntityProjected(out: ExtensibleObjectOutput, entity: PurchaseItem, projection: PurchaseItem) {
        out.beginObject()
        entity.id?.let { out.name("id").value(it) }
        if (projection.amount != null) {
            out.name("amount")
            entity.amount?.let { out.value(it.toLong()) } ?: out.nullValue()
        }
        if (projection.price != null) {
            out.name("price")
            entity.price?.let { out.value(it) } ?: out.nullValue()
        }
        if (projection.product != null) {
            out.name("product")
            entity.product?.let { productCodec.writeEntity(out, it) } ?: out.nullValue()
        }
        if (projection.purchase != null) {
            out.name("purchaseId")
            entity.purchaseId?.let { out.value(it) } ?: out.nullValue()
        }
        out.endObject()
    }

    override fun computeProjection(newEntity: PurchaseItem, oldEntity: PurchaseItem): PurchaseItem {
        val pv = ProjectionValues
        val projection = PurchaseItem()
        if (newEntity.amount != oldEntity.amount) projection.amount = pv.i32
        if (newEntity.price != oldEntity.price) projection.price = pv.f64
        if (newEntity.productId != oldEntity.productId) projection.product = Product().apply { id = pv.i64 }
        if (newEntity.purchaseId != oldEntity.purchaseId) projection.purchase = Purchase().apply { id = pv.i64 }
        return projection
    }

    override fun readEntity(input: ExtensibleObjectInput): PurchaseItem {
        val item = PurchaseItem()
        input.beginObject()
        while (input.hasNext()) {
            when (input.nextName()) {
                "id" -> item.id = InputCoerceUtils.asLong(input)
                "amount" -> item.amount = InputCoerceUtils.asInteger(input)
                "price" -> item.price = InputCoerceUtils.asDouble(input)
                "product" -> item.product = readProduct(input)
                "purchaseId" -> item.purchase = ref(::Purchase, InputCoerceUtils.asLong(input)) { id = it }
                "purchase" -> item.purchase =
                    if (input.peek() == SerializationToken.NULL) input.nextNull() else purchaseCodec.readEntity(input)
                else -> input.skipValue()
            }
        }
        input.endObject()
        return item
    }

    override fun readEntityForUpdate(input: ExtensibleObjectInput): ModelCodec.UpdateData<PurchaseItem> {
        val pv = ProjectionValues
        val entity = PurchaseItem()
        val projection = PurchaseItem()
        input.beginObject()
        while (input.hasNext()) {
            when (input.nextName()) {
                "id" -> { entity.id = InputCoerceUtils.asLong(input); projection.id = pv.i64 }
                "amount" -> { entity.amount = InputCoerceUtils.asInteger(input); projection.amount = pv.i32 }
                "price" -> { entity.price = InputCoerceUtils.asDouble(input); projection.price = pv.f64 }
                "product" -> {
                    entity.product = readProduct(input)
                    projection.product = Product().apply { id = pv.i64 }
                }
                "purchaseId" -> {
                    entity.purchase = ref(::Purchase, InputCoerceUtils.asLong(input)) { id = it }
                    projection.purchase = Purchase().apply { id = pv.i64 }
                }
                else -> input.skipValue()
            }
        }
        input.endObject()
        return ModelCodec.UpdateData(entity, projection)
    }

    private fun readProduct(input: ExtensibleObjectInput): Product? =
        if (input.peek() == SerializationToken.NULL) input.nextNull() else productCodec.readEntity(input)

    override fun writeCriteriaFields(out: ExtensibleObjectOutput, criteria: PurchaseItemCriteria) {
        CriterionCodec.refuseAnyOf(criteria)
        CriterionCodec.write(out, "purchaseItemId", criteria.purchaseItemId, CriterionCodec.LONG_OUT)
        CriterionCodec.write(out, "purchaseId", criteria.purchaseId, CriterionCodec.LONG_OUT)
        CriterionCodec.write(out, "productId", criteria.productId, CriterionCodec.LONG_OUT)
        CriterionCodec.write(out, "amount", criteria.amount, CriterionCodec.INT_OUT)
        CriterionCodec.write(out, "price", criteria.price, CriterionCodec.DOUBLE_OUT)
        CriterionCodec.write(out, "userId", criteria.userId, CriterionCodec.LONG_OUT)
        criteria.orderBy?.let { out.name("orderBy").value(it.name) }
    }

    override fun readCriteriaField(input: ExtensibleObjectInput, fieldName: String, criteria: PurchaseItemCriteria): Boolean {
        when (fieldName) {
            "purchaseItemId" -> CriterionCodec.read(input, criteria.purchaseItemId, CriterionCodec.LONG_IN)
            "purchaseId" -> CriterionCodec.read(input, criteria.purchaseId, CriterionCodec.LONG_IN)
            "productId" -> CriterionCodec.read(input, criteria.productId, CriterionCodec.LONG_IN)
            "amount" -> CriterionCodec.read(input, criteria.amount, CriterionCodec.INT_IN)
            "price" -> CriterionCodec.read(input, criteria.price, CriterionCodec.DOUBLE_IN)
            "userId" -> CriterionCodec.read(input, criteria.userId, CriterionCodec.LONG_IN)
            "orderBy" -> CriterionCodec.readOrderBy(input, PurchaseItemCriteria.OrderBy.entries)?.let { criteria.withOrderBy(it) }
            CriterionCodec.ANY_OF -> throw CriterionCodec.anyOfDoesNotTravel()
            else -> return false
        }
        return true
    }

    override fun getProjection(criteria: PurchaseItemCriteria): PurchaseItem? = criteria.projection

    override fun setGeneratedId(entity: PurchaseItem, id: Long) {
        entity.id = id
    }
}
