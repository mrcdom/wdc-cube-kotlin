package br.com.wdc.store.api.impl.product

import br.com.wdc.store.api.impl.StoreCaller
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.server.ApiContext
import br.com.wdc.framework.api.server.ApiCall
import br.com.wdc.framework.api.server.ApiRegistry
import br.com.wdc.framework.api.server.requireRole
import br.com.wdc.framework.domain.projection.PV
import br.com.wdc.framework.domain.repository.RowCap
import br.com.wdc.store.api.product.ProductImageUpdate
import br.com.wdc.store.api.product.ProductListQuery
import br.com.wdc.store.api.product.ProductPricesQuery
import br.com.wdc.store.api.product.ProductPricesQuery.ProductPrice
import br.com.wdc.store.api.product.ProductPriceUpdate
import br.com.wdc.store.api.product.ProductQuery
import br.com.wdc.store.api.product.ProductStructs
import br.com.wdc.store.api.product.ProductStructs.ProductItem
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.product.ProductRepository

/**
 * The products' actions. The catalog is the same for every signed-in user; an image is public, as a page shows it.
 * Each reads only the fields its answer has. An action for some roles checks them as its implementation is made,
 * before it reads anything: a user who may not run it learns nothing about the products either.
 */
object ProductApiImpls {

    fun register(registry: ApiRegistry<StoreCaller>) = with(registry) {
        register(ProductListQuery, ::ProductListQueryImpl)
        register(ProductQuery, ::ProductQueryImpl)
        register(ProductPriceUpdate, ::ProductPriceUpdateImpl)
        register(ProductImageUpdate, ::ProductImageUpdateImpl)
        register(ProductPricesQuery, ::ProductPricesQueryImpl)
    }

    /** The catalog by name, up to the limit asked for. */
    private class ProductListQueryImpl(context: ApiContext<StoreCaller>) :
        ApiCall<ProductListQuery, List<ProductItem>> {

        private val products by lazy { ProductRepository.BEAN.get() }

        override suspend fun run(action: ProductListQuery): List<ProductItem> {
            val limit = action.limit ?: RowCap.MAX_ROWS
            if (limit !in 1..RowCap.MAX_ROWS) {
                throw ApiException(Api.Error.INVALID_INPUT, "limit from 1 to ${RowCap.MAX_ROWS}")
            }
            val projection = Product().apply {
                id = PV.i64
                name = PV.str
                price = PV.f64
            }
            val criteria = ProductCriteria().withProjection(projection).withOrderBy(ProductCriteria.OrderBy.NAME_A_TO_Z)
            return products.fetch(criteria, offset = 0, limit = limit).mapNotNull { product ->
                ProductItem(product.id ?: return@mapNotNull null, product.name.orEmpty(), product.price ?: 0.0)
            }
        }
    }

    /** A product as a screen shows it. */
    private class ProductQueryImpl(context: ApiContext<StoreCaller>) :
        ApiCall<ProductQuery, ProductItem> {

        private val products by lazy { ProductRepository.BEAN.get() }

        override suspend fun run(action: ProductQuery): ProductItem = products.itemOf(action.productId)
    }

    /** A product's new price, for the roles that may change it. */
    private class ProductPriceUpdateImpl(context: ApiContext<StoreCaller>) : ApiCall<ProductPriceUpdate, ProductItem> {

        init {
            context.requireRole(ProductPriceUpdate.ROLES)
        }

        private val products by lazy { ProductRepository.BEAN.get() }

        override suspend fun run(action: ProductPriceUpdate): ProductItem {
            if (!ProductPriceUpdate.isValid(action.price)) throw ApiException(ProductStructs.Error.INVALID_PRICE)
            val changed = products.update(
                Product().apply { id = action.productId; price = action.price },
                null,
                Product().apply { price = PV.f64 },
            )
            if (!changed) throw ApiException(ProductStructs.Error.NOT_FOUND)
            return products.itemOf(action.productId)
        }
    }

    /**
     * A product's new image, for the roles that may change it, reporting each step: the image is judged by its bytes,
     * never by a name or a type the client gives.
     */
    private class ProductImageUpdateImpl(private val context: ApiContext<StoreCaller>) :
        ApiCall<ProductImageUpdate, Unit> {

        init {
            context.requireRole(ProductImageUpdate.ROLES)
        }

        private val products by lazy { ProductRepository.BEAN.get() }

        override suspend fun run(action: ProductImageUpdate) {
            val progress = context.progress(action)
            progress.report(ProductImageUpdate.Step.CHECKING)
            if (!ProductImageUpdate.isValid(action.image)) throw ApiException(ProductStructs.Error.INVALID_IMAGE)
            progress.report(ProductImageUpdate.Step.SAVING)
            if (!products.updateImage(action.productId, action.image)) throw ApiException(ProductStructs.Error.NOT_FOUND)
        }
    }

    /** The prices of the products asked for, those that exist. */
    private class ProductPricesQueryImpl(context: ApiContext<StoreCaller>) :
        ApiCall<ProductPricesQuery, List<ProductPrice>> {

        private val products by lazy { ProductRepository.BEAN.get() }

        override suspend fun run(action: ProductPricesQuery): List<ProductPrice> {
            val ids = action.productIds.toSet()
            if (ids.size > RowCap.MAX_ROWS) {
                throw ApiException(Api.Error.INVALID_INPUT, "At most ${RowCap.MAX_ROWS} products")
            }
            if (ids.isEmpty()) return emptyList()
            val projection = Product().apply {
                id = PV.i64
                price = PV.f64
            }
            val criteria = ProductCriteria().withProjection(projection).withProductId { it.isIn(ids) }
            return products.fetch(criteria, offset = 0, limit = ids.size).mapNotNull { product ->
                ProductPrice(product.id ?: return@mapNotNull null, product.price ?: return@mapNotNull null)
            }
        }
    }

    /** A product as a screen shows it, with its description; `product.NOT_FOUND` when there is none. */
    private suspend fun ProductRepository.itemOf(productId: Long): ProductItem {
        val projection = Product().apply {
            id = PV.i64
            name = PV.str
            price = PV.f64
            description = PV.str
        }
        val product = fetchById(productId, projection) ?: throw ApiException(ProductStructs.Error.NOT_FOUND)
        return ProductItem(productId, product.name.orEmpty(), product.price ?: 0.0, product.description)
    }
}
