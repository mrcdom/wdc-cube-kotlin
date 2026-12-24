package br.com.wdc.store.persistence.repository.product

import br.com.wdc.framework.domain.repository.RowCap
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.framework.domain.exception.NotFoundException
import br.com.wdc.framework.jooq.CriterionTranslator
import br.com.wdc.framework.jooq.DataGuard
import br.com.wdc.framework.jooq.JsonChildQueryBuilder
import br.com.wdc.framework.jooq.JsonQuery
import br.com.wdc.framework.jooq.JsonQueryBuilder
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.product.ProductCriteria.OrderBy
import br.com.wdc.store.domain.StoreTransactions
import br.com.wdc.store.domain.product.ProductRepository
import br.com.wdc.store.persistence.repository.BaseRepositoryImpl
import br.com.wdc.store.persistence.scheme.sequences.SQ_PRODUCT
import br.com.wdc.store.persistence.scheme.tables.EnProduct
import br.com.wdc.store.persistence.scheme.tables.references.EN_PRODUCT
import org.jooq.Condition
import org.jooq.SortField
import org.jooq.impl.DSL

class ProductRepositoryImpl : BaseRepositoryImpl(), ProductRepository {

    override suspend fun insert(bean: Product, projection: Product?): Boolean {
        if (bean.image?.isEmpty() == true) bean.image = null // an empty image is no image
        // the given id is kept (the demo data load writes fixed ids)
        if (bean.id == null) bean.id = dsl().nextval(SQ_PRODUCT)
        bean.description = ProductDescriptions.sanitized(bean.description)
        return QUERY.insert(bean, projection)
    }

    override suspend fun update(newBean: Product, oldBean: Product?, projection: Product?): Boolean {
        val id = newBean.id ?: throw InvalidRequestException("update of Product without the key (id)")
        // without a projection, the image too: a field with a value is written, as through the API (the default
        // projection of a read leaves the image out, but an update that carries one means to write it)
        val prj = projection ?: ownFieldsProjection().also { it.image = ProjectionValues.bin }
        // no projection nor oldBean: compares with the empty entity, and only fields with a value go into the UPDATE
        val base = oldBean ?: if (projection == null) Product() else null

        val step = dsl().update(EN_PRODUCT).set(EN_PRODUCT.ID, id)
        var hasChanges = false
        if (changed(newBean, base, prj) { it.name }) {
            step.set(EN_PRODUCT.NAME, newBean.name)
            hasChanges = true
        }
        if (changed(newBean, base, prj) { it.price }) {
            step.set(EN_PRODUCT.PRICE, newBean.price?.let(DataGuard::decimal))
            hasChanges = true
        }
        if (changed(newBean, base, prj) { it.description }) {
            step.set(EN_PRODUCT.DESCRIPTION, ProductDescriptions.sanitized(newBean.description))
            hasChanges = true
        }
        val imageWritten = changed(newBean, base, prj) { it.image }
        if (imageWritten) {
            step.set(EN_PRODUCT.IMAGE, newBean.image?.takeIf { it.isNotEmpty() }) // an empty image is no image
            hasChanges = true
        }
        if (!hasChanges) {
            return false
        }
        val updated = step.where(EN_PRODUCT.ID.eq(id)).execute() > 0
        if (updated && imageWritten) imageChanged(id)
        return updated
    }

    /**
     * Deletes by the key ([ProductCriteria.productId]), which the other fields may only narrow: a product is a row of
     * the catalog that purchases point at, never one of a set picked by its name or price.
     */
    override suspend fun delete(criteria: ProductCriteria): Int {
        if (!criteria.hasProductId()) {
            throw InvalidRequestException("a product is deleted by its key (productId)")
        }
        val condition = conditions(EN_PRODUCT, criteria)
        // a deleted product's image goes from the cache with it: the route that serves it is public
        val ids = dsl().select(EN_PRODUCT.ID).from(EN_PRODUCT).where(condition).fetch(EN_PRODUCT.ID)
        val deleted = dsl().deleteFrom(EN_PRODUCT).where(condition).execute()
        for (id in ids) if (id != null) imageChanged(id)
        return deleted
    }

    override suspend fun count(criteria: ProductCriteria): Int =
        dsl().selectCount().from(EN_PRODUCT).where(conditions(EN_PRODUCT, criteria)).fetchOne()!!.value1()

    override suspend fun fetch(criteria: ProductCriteria, offset: Int, limit: Int): List<Product> {
        val queryLimit = RowCap.queryLimit(offset, limit)
        return RowCap.fetched(
            requestedLimit = limit,
            rows = QUERY.fetchToList(projectionFrom(criteria)) { t, q ->
                val step = q.where(conditions(t, criteria))
                step.orderBy(orderingOf(t, criteria))
                step.limit(queryLimit)
                if (offset > 0) step.offset(offset)
            },
        )
    }

    override suspend fun fetchImage(productId: Long): ByteArray? {
        val projection = Product().apply { id = 0L; image = ByteArray(0) }
        val product = QUERY.fetchOne(projection) { t, q -> q.where(t.ID.eq(productId)) }
            ?: throw NotFoundException("Product not found: $productId")
        return product.image
    }

    /** An empty [image] is no image: the column goes back to `NULL`, and [fetchImage] answers `null`. */
    override suspend fun updateImage(productId: Long, image: ByteArray): Boolean {
        val updated = dsl().update(EN_PRODUCT).set(EN_PRODUCT.IMAGE, image.takeIf { it.isNotEmpty() })
            .where(EN_PRODUCT.ID.eq(productId)).execute() > 0
        if (updated) imageChanged(productId)
        return updated
    }

    /**
     * The product's image changed: drop it from [ProductImageCache] only once the write commits — dropping earlier
     * would let a read in between (which sees the committed, old image) put it back, and a write rolled back changed
     * nothing. Outside a transaction, "once it commits" is now.
     */
    private suspend fun imageChanged(productId: Long) {
        val transactions = StoreTransactions.BEAN.getOrNull()
        if (transactions == null) ProductImageCache.changed(productId) else transactions.afterCommit { ProductImageCache.changed(productId) }
    }

    /** The criteria's projection, with the id ensured; without one, the default. */
    private fun projectionFrom(criteria: ProductCriteria): Product {
        val projection = criteria.projection ?: return ownFieldsProjection()
        if (projection.id == null) {
            projection.id = 0L
        }
        return projection
    }

    companion object {
        val QUERY: JsonQuery<Product, EnProduct> = JsonQueryBuilder<Product, EnProduct>()
            .setAlias("p")
            .setBeanFactory(::Product)
            .setTableFactory { alias -> EN_PRODUCT.`as`(alias) }
            .setDSLContextSupplier(BaseRepositoryImpl::dsl)
            .setOrdering(::orderingOf)
            .addI64("id", { it.id }, { b, v -> b.id = v }, { it.ID })
            .addStr("name", { it.name }, { b, v -> b.name = v }, { it.NAME })
            .addF64("price", { it.price }, { b, v -> b.price = v }, { it.PRICE })
            .addStr("description", { it.description }, { b, v -> b.description = v }, { it.DESCRIPTION })
            .addBin("image", { it.image }, { b, v -> b.image = v }, { it.IMAGE })
            .build()

        /**
         * Every ordering by a non-unique field breaks ties by the key. Without one, the key: rows in no order come in
         * whatever order the database finds them, and a slice of that (`offset`, `limit`) is no page of anything.
         */
        fun orderingOf(t: EnProduct, criteria: Any?): List<SortField<*>> {
            val c = criteria as? ProductCriteria ?: return listOf(t.ID.asc())
            return when (c.orderBy ?: return listOf(t.ID.asc())) {
                OrderBy.OLDEST_FIRST -> listOf(t.ID.asc())
                OrderBy.NEWEST_FIRST -> listOf(t.ID.desc())
                OrderBy.NAME_A_TO_Z -> listOf(t.NAME.asc(), t.ID.asc())
                OrderBy.CHEAPEST_FIRST -> listOf(t.PRICE.asc(), t.ID.asc())
                OrderBy.MOST_EXPENSIVE_FIRST -> listOf(t.PRICE.desc(), t.ID.asc())
            }
        }

        /** Condition of the product criteria in a relation (the criteria comes from the projection collection). */
        fun applyConditions(cq: JsonChildQueryBuilder<*, EnProduct>): Condition =
            cq.criteriaAs<ProductCriteria>()?.let { conditions(cq.childTable, it) } ?: DSL.noCondition()

        private fun conditions(t: EnProduct, criteria: ProductCriteria): Condition = CriterionTranslator.and(
            listOf(
                CriterionTranslator.translate(t.ID, criteria.productId),
                CriterionTranslator.translate(t.NAME, criteria.name),
                CriterionTranslator.translate(t.PRICE, criteria.price) { DataGuard.decimal(it) },
                CriterionTranslator.translate(t.DESCRIPTION, criteria.description),
                CriterionTranslator.anyOf(criteria.anyOf) { conditions(t, it) },
            )
        )
    }
}
