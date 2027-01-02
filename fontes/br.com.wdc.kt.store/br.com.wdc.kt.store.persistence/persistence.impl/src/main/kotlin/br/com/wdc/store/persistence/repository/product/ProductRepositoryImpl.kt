package br.com.wdc.store.persistence.repository.product

import br.com.wdc.framework.domain.repository.RowCap
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.projection.PV
import br.com.wdc.framework.domain.exception.NotFoundException
import br.com.wdc.framework.jooq.ChangedColumns
import br.com.wdc.framework.jooq.CriterionTranslator
import br.com.wdc.framework.jooq.DataGuard
import br.com.wdc.framework.jooq.JsonChildQueryBuilder
import br.com.wdc.framework.jooq.JsonQuery
import br.com.wdc.framework.jooq.JsonQueryBuilder
import br.com.wdc.framework.jooq.NewColumns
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
import org.jooq.SQLDialect
import org.jooq.SortField
import org.jooq.impl.DSL

class ProductRepositoryImpl : BaseRepositoryImpl(), ProductRepository {

    override suspend fun insert(bean: Product, projection: Product?): Boolean {
        val dsl = dsl()
        // the given id is kept (the demo data load writes fixed ids)
        val id = bean.id ?: dsl.nextval(SQ_PRODUCT).also { bean.id = it }
        // the bean keeps what is recorded: an empty image is no image, and the description is the one sanitized
        if (bean.image?.isEmpty() == true) bean.image = null
        bean.description = ProductDescriptions.sanitized(bean.description)

        // the price as the column keeps it (2.675 is recorded as 2.68), so the bean holds what a fetch reads; like
        // every write, in a transaction (see PurchaseItemRepositoryImpl.insertRow on RETURNING in H2)
        val inserted = NewColumns(dsl, EN_PRODUCT, bean, projection)
            .put(EN_PRODUCT.ID, id)
            .set(EN_PRODUCT.NAME, Product::name)
            .set(EN_PRODUCT.PRICE, Product::price) { it?.let(DataGuard::decimal) }
            .set(EN_PRODUCT.DESCRIPTION, Product::description)
            .set(EN_PRODUCT.IMAGE, Product::image)
            .insert()
            .returning(EN_PRODUCT.PRICE)
            .fetchOne() ?: return false
        bean.price = inserted.get(EN_PRODUCT.PRICE)?.toDouble()
        return true
    }

    override suspend fun update(newBean: Product, oldBean: Product?, projection: Product?): Boolean {
        val id = newBean.id ?: throw InvalidRequestException("update of Product without the key (id)")
        // without a projection, the image too: a field with a value is written, as through the API (the default
        // projection of a read leaves the image out, but an update that carries one means to write it)
        val prj = projection ?: ownFieldsProjection().also { it.image = PV.bin }
        // no projection nor oldBean: compares with the empty entity, and only fields with a value go into the UPDATE
        val base = oldBean ?: if (projection == null) Product() else null

        val columns = ChangedColumns(dsl(), EN_PRODUCT, newBean, base, prj)
        columns.set(EN_PRODUCT.NAME, Product::name)
        columns.set(EN_PRODUCT.PRICE, Product::price) { it?.let(DataGuard::decimal) }
        columns.set(EN_PRODUCT.DESCRIPTION, Product::description, ProductDescriptions::sanitized)
        // an empty image is no image
        val imageWritten = columns.set(EN_PRODUCT.IMAGE, Product::image) { it?.takeIf(ByteArray::isNotEmpty) }
        val updated = columns.execute(EN_PRODUCT.ID.eq(id))
        if (updated && imageWritten) imageChanged(id)
        return updated
    }

    /**
     * Deletes the products the criteria picks; a product a purchase holds is refused by the database, and the delete
     * with it. The images of exactly the rows deleted go from the cache with them, by id: the route that serves them
     * is public, and a row that starts to match the criteria while the delete runs is not deleted without its image.
     */
    override suspend fun delete(criteria: ProductCriteria): Int {
        requireFilter(criteria, "Product")
        val dsl = dsl()
        val condition = conditions(EN_PRODUCT, criteria)
        if (dsl.dialect().family() == SQLDialect.POSTGRES) {
            // one statement, which the database carries out whole or not at all, and which names the rows it took
            val deleted = dsl.deleteFrom(EN_PRODUCT).where(condition).returning(EN_PRODUCT.ID).fetch(EN_PRODUCT.ID)
            for (id in deleted) if (id != null) imageChanged(id)
            return deleted.size
        }
        // H2 has no DELETE … RETURNING of its own (jOOQ makes one of a select over the delete): the keys are read first,
        // and only the rows of those keys are deleted, by a plain DELETE that a reference refuses whole
        val ids = dsl.select(EN_PRODUCT.ID).from(EN_PRODUCT).where(condition).fetch(EN_PRODUCT.ID).filterNotNull()
        if (ids.isEmpty()) return 0
        val deleted = dsl.deleteFrom(EN_PRODUCT).where(EN_PRODUCT.ID.`in`(ids)).execute()
        // a key another delete took meanwhile left the cache with that delete: dropping it again is harmless
        if (deleted > 0) for (id in ids) imageChanged(id)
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

    /**
     * Outside a transaction, what was read is kept in [ProductImageCache], and read from it the next time: the original
     * once, and each size it was resized to. Inside one, the database alone: the transaction may have written the
     * image itself, and the cache keeps only what was committed. A product with no image is not kept: it is read again.
     */
    override suspend fun fetchImage(productId: Long, size: Int?): ByteArray? {
        if (size != null && size < 1) throw InvalidRequestException("An image is resized to 1 pixel or more, not $size")
        if (inTransaction()) {
            val original = readImage(productId) ?: return null
            return if (size == null) original else ProductImageScaling.scaled(original, size)
        }

        ProductImageCache[productId, size]?.let { return it }
        // taken before the read: an image changed meanwhile is not put back by this read, which saw the old one
        val generation = ProductImageCache.generation()
        val original = ProductImageCache[productId]
            ?: readImage(productId)?.also { ProductImageCache.put(productId, null, it, generation) }
            ?: return null
        if (size == null) return original
        return ProductImageScaling.scaled(original, size).also { ProductImageCache.put(productId, size, it, generation) }
    }

    /** The image as the database has it; [NotFoundException] when there is no such product. */
    private suspend fun readImage(productId: Long): ByteArray? {
        val projection = Product().apply { id = 0L; image = ByteArray(0) }
        val product = QUERY.fetchOne(projection) { t, q -> q.where(t.ID.eq(productId)) }
            ?: throw NotFoundException("Product not found: $productId")
        return product.image
    }

    private suspend fun inTransaction(): Boolean = StoreTransactions.BEAN.getOrNull()?.supports { it.isActive() } ?: false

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
