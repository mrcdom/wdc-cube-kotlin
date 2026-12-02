package br.com.wdc.store.persistence.repository.purchaseitem

import br.com.wdc.framework.domain.repository.RowCap
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.framework.jooq.CriterionTranslator
import br.com.wdc.framework.jooq.DataGuard
import br.com.wdc.framework.jooq.JsonChildQueryBuilder
import br.com.wdc.framework.jooq.JsonQuery
import br.com.wdc.framework.jooq.JsonQueryBuilder
import br.com.wdc.store.domain.purchaseitem.PurchaseItem
import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria
import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria.OrderBy
import br.com.wdc.store.domain.purchaseitem.PurchaseItemRepository
import br.com.wdc.store.persistence.repository.BaseRepositoryImpl
import br.com.wdc.store.persistence.repository.product.ProductRepositoryImpl
import br.com.wdc.store.persistence.repository.purchase.PurchaseRepositoryImpl
import br.com.wdc.store.persistence.scheme.sequences.SQ_PURCHASEITEM
import br.com.wdc.store.persistence.scheme.tables.EnPurchaseitem
import br.com.wdc.store.persistence.scheme.tables.references.EN_PRODUCT
import br.com.wdc.store.persistence.scheme.tables.references.EN_PURCHASE
import br.com.wdc.store.persistence.scheme.tables.references.EN_PURCHASEITEM
import org.jooq.Condition
import org.jooq.SortField
import org.jooq.impl.DSL

class PurchaseItemRepositoryImpl : BaseRepositoryImpl(), PurchaseItemRepository {

    override suspend fun insert(bean: PurchaseItem, projection: PurchaseItem?): Boolean = insertRow(bean, projection)

    override suspend fun update(newBean: PurchaseItem, oldBean: PurchaseItem?, projection: PurchaseItem?): Boolean {
        val id = newBean.id ?: throw InvalidRequestException("purchase item update requires the id")
        val prj = projection ?: ownFieldsProjection()
        // no projection nor oldBean: compares with the empty entity, and only fields with a value go into the UPDATE
        val base = oldBean ?: if (projection == null) PurchaseItem() else null

        val step = dsl().update(EN_PURCHASEITEM).set(EN_PURCHASEITEM.ID, id)
        var hasChanges = false
        if (changed(newBean, base, prj) { it.purchaseId }) {
            step.set(EN_PURCHASEITEM.PURCHASEID, newBean.purchaseId)
            hasChanges = true
        }
        val productChanged = changed(newBean, base, prj) { it.productId }
        if (productChanged) {
            step.set(EN_PURCHASEITEM.PRODUCTID, newBean.productId)
            hasChanges = true
        }
        if (changed(newBean, base, prj) { it.amount }) {
            newBean.amount?.let(::checkAmount)
            step.set(EN_PURCHASEITEM.AMOUNT, newBean.amount)
            hasChanges = true
        }
        // The price is the product's, here too: an update that touches the price or the product takes it from the
        // product the row ends up with, on every path — in process as through the API. The value sent is not used,
        // but it is read: one no column holds is refused.
        val priceChanged = changed(newBean, base, prj) { it.price }
        if (priceChanged) newBean.price?.let(DataGuard::decimal)
        if (productChanged || priceChanged) {
            val productId = if (productChanged) DSL.`val`(newBean.productId) else EN_PURCHASEITEM.PRODUCTID
            step.set(EN_PURCHASEITEM.PRICE, DSL.field(DSL.select(EN_PRODUCT.PRICE).from(EN_PRODUCT).where(EN_PRODUCT.ID.eq(productId))))
            hasChanges = true
        }
        if (!hasChanges) {
            return false
        }
        return step.where(EN_PURCHASEITEM.ID.eq(id)).execute() > 0
    }

    override suspend fun delete(criteria: PurchaseItemCriteria): Int {
        if (criteria.criterions().none { it.isSet() }) {
            throw InvalidRequestException("purchase item delete requires at least one criteria field set")
        }
        return dsl().deleteFrom(EN_PURCHASEITEM).where(conditions(EN_PURCHASEITEM, criteria, "xp0")).execute()
    }

    override suspend fun count(criteria: PurchaseItemCriteria): Int =
        dsl().selectCount().from(EN_PURCHASEITEM).where(conditions(EN_PURCHASEITEM, criteria, "xp0")).fetchOne()!!.value1()

    override suspend fun fetch(criteria: PurchaseItemCriteria, offset: Int, limit: Int): List<PurchaseItem> {
        val queryLimit = RowCap.queryLimit(offset, limit)
        return RowCap.fetched(
            requestedLimit = limit,
            rows = QUERY.fetchToList(projectionFrom(criteria)) { t, q ->
                val step = q.where(conditions(t, criteria, "xp0"))
                step.orderBy(orderingOf(t, criteria))
                step.limit(queryLimit)
                if (offset > 0) step.offset(offset)
            },
        )
    }

    /** The criteria's projection, with the id ensured; without one, the default. */
    private fun projectionFrom(criteria: PurchaseItemCriteria): PurchaseItem {
        val projection = criteria.projection ?: return ownFieldsProjection()
        if (projection.id == null) {
            projection.id = 0L
        }
        return projection
    }

    companion object {
        /**
         * What a query that starts from the items makes of the projection it is asked for.
         *
         * An item's purchase does not bring its items: `items` of a purchase is the way back of `purchase` of an item,
         * so every item read would carry the whole collection it belongs to — for the N items of one purchase, N×N
         * rows, with whatever is asked of each (the products' images). Whoever wants them asks the purchase.
         */
        private fun reviseProjection(projection: PurchaseItem): PurchaseItem {
            if (projection.purchase?.items != null) {
                throw InvalidRequestException("An item's purchase does not bring its items: ask the purchase for them")
            }
            return projection
        }

        val QUERY: JsonQuery<PurchaseItem, EnPurchaseitem> = JsonQueryBuilder<PurchaseItem, EnPurchaseitem>()
            .setAlias("pi")
            .setBeanFactory(::PurchaseItem)
            .setTableFactory { alias -> EN_PURCHASEITEM.`as`(alias) }
            .setDSLContextSupplier(BaseRepositoryImpl::dsl)
            .setOrdering(::orderingOf)
            .setProjectionRule(::reviseProjection)
            .addI64("id", { it.id }, { b, v -> b.id = v }, { it.ID })
            .addI32("amount", { it.amount }, { b, v -> b.amount = v }, { it.AMOUNT })
            .addF64("price", { it.price }, { b, v -> b.price = v }, { it.PRICE })
            // the relations are declared on demand: purchase and item reference each other
            .lazy { qb ->
                qb.addBeanField(
                    "purchase", { it.purchase }, { b, v -> b.purchase = v }, PurchaseRepositoryImpl.QUERY,
                    { cq ->
                        cq.where()
                            .and(cq.childTable.ID.eq(cq.superTable.PURCHASEID))
                            .and(PurchaseRepositoryImpl.applyConditions(cq))
                    },
                    { key -> key.addI64("id") { it.PURCHASEID } },
                )
                qb.addBeanField(
                    "product", { it.product }, { b, v -> b.product = v }, ProductRepositoryImpl.QUERY,
                    { cq ->
                        cq.where()
                            .and(cq.childTable.ID.eq(cq.superTable.PRODUCTID))
                            .and(ProductRepositoryImpl.applyConditions(cq))
                    },
                    { key -> key.addI64("id") { it.PRODUCTID } },
                )
            }
            .build()

        /**
         * Every ordering by a non-unique field breaks ties by the key. Without one, the key: rows in no order come in
         * whatever order the database finds them, and a slice of that (`offset`, `limit`) is no page of anything.
         */
        fun orderingOf(t: EnPurchaseitem, criteria: Any?): List<SortField<*>> {
            val c = criteria as? PurchaseItemCriteria ?: return listOf(t.ID.asc())
            return when (c.orderBy ?: return listOf(t.ID.asc())) {
                OrderBy.OLDEST_FIRST -> listOf(t.ID.asc())
                OrderBy.NEWEST_FIRST -> listOf(t.ID.desc())
                OrderBy.MOST_EXPENSIVE_FIRST -> listOf(t.PRICE.desc(), t.ID.asc())
                OrderBy.LARGEST_QUANTITY_FIRST -> listOf(t.AMOUNT.desc(), t.ID.asc())
            }
        }

        /** Condition of the item criteria in a relation (the criteria comes from the projection collection). */
        fun applyConditions(cq: JsonChildQueryBuilder<*, EnPurchaseitem>): Condition =
            cq.criteriaAs<PurchaseItemCriteria>()?.let { conditions(cq.childTable, it, cq.uniqueName("xp")) } ?: DSL.noCondition()

        /** Writes the item row — also used by the purchase insert cascade. */
        /**
         * Inserts an item (alone or with its purchase). **Its price is the product's, read here**, whatever the
         * caller sent: the server prices every item, on every path (in process, REST, checkout). An item without a
         * product, or of one that does not exist, is refused.
         */
        internal fun insertRow(bean: PurchaseItem, projection: PurchaseItem?): Boolean {
            bean.amount?.let(::checkAmount)
            // the price given is replaced by the product's, but it is still read: one no number holds is a malformed
            // request here as it is on the wire, where JSON cannot carry it
            bean.price?.let(DataGuard::decimal)
            bean.price = productPrice(bean.productId)
            projection?.let { if (it.price == null) it.price = ProjectionValues.f64 }
            if (bean.id == null) bean.id = BaseRepositoryImpl.dsl().nextval(SQ_PURCHASEITEM)
            return QUERY.insert(bean, projection)
        }

        private fun productPrice(productId: Long?): Double {
            val id = productId ?: throw InvalidRequestException("purchase item without the product")
            val row = BaseRepositoryImpl.dsl().select(EN_PRODUCT.PRICE).from(EN_PRODUCT).where(EN_PRODUCT.ID.eq(id))
                .fetchOne() ?: throw InvalidRequestException("unknown product: $id")
            return row.value1()?.toDouble() ?: throw InvalidRequestException("product $id has no price")
        }

        private fun checkAmount(amount: Int) {
            if (amount <= 0) {
                throw InvalidRequestException("the item quantity must be greater than zero")
            }
        }

        private fun conditions(t: EnPurchaseitem, criteria: PurchaseItemCriteria, purchaseAlias: String): Condition =
            CriterionTranslator.and(
                listOf(
                    CriterionTranslator.translate(t.ID, criteria.purchaseItemId),
                    CriterionTranslator.translate(t.PURCHASEID, criteria.purchaseId),
                    CriterionTranslator.translate(t.PRODUCTID, criteria.productId),
                    CriterionTranslator.translate(t.AMOUNT, criteria.amount),
                    CriterionTranslator.translate(t.PRICE, criteria.price) { DataGuard.decimal(it) },
                    existsPurchaseOfUser(t, criteria, purchaseAlias),
                    CriterionTranslator.anyOf(criteria.anyOf) { conditions(t, it, purchaseAlias) },
                )
            )

        /**
         * Items whose purchases belong to the requested user. The user owns the purchase, not the item: the
         * condition applies to the purchase, correlated by the foreign key.
         */
        private fun existsPurchaseOfUser(t: EnPurchaseitem, criteria: PurchaseItemCriteria, purchaseAlias: String): Condition? {
            if (!criteria.hasUserId()) {
                return null
            }
            val purchase = EN_PURCHASE.`as`(purchaseAlias)
            val onUser = CriterionTranslator.translate(purchase.USERID, criteria.userId) ?: return null
            return DSL.exists(DSL.selectOne().from(purchase).where(purchase.ID.eq(t.PURCHASEID)).and(onUser))
        }
    }
}
