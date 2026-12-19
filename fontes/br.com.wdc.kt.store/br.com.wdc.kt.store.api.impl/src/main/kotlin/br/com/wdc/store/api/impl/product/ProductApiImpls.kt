package br.com.wdc.store.api.impl.product

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.server.ApiRegistry
import br.com.wdc.framework.domain.exception.NotFoundException
import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.framework.domain.repository.RowCap
import br.com.wdc.store.api.product.ProductImageQuery
import br.com.wdc.store.api.product.ProductListQuery
import br.com.wdc.store.api.product.ProductPricesQuery
import br.com.wdc.store.api.product.ProductPricesQuery.ProductPrice
import br.com.wdc.store.api.product.ProductQuery
import br.com.wdc.store.api.product.ProductStructs
import br.com.wdc.store.api.product.ProductStructs.ProductItem
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.product.ProductRepository

/**
 * The products' actions. The catalog is the same for every signed-in user; an image is public, as a page shows it.
 * Each reads only the fields its answer has.
 */
object ProductApiImpls {

    private val products: ProductRepository get() = ProductRepository.BEAN.get()

    fun register(registry: ApiRegistry<Long>) = with(registry) {
        on(ProductListQuery) { action ->
            val limit = action.limit ?: RowCap.MAX_ROWS
            if (limit !in 1..RowCap.MAX_ROWS) throw ApiException(Api.Error.INVALID_INPUT, "limit is 1 to ${RowCap.MAX_ROWS}")
            val projection = Product().apply {
                id = ProjectionValues.i64
                name = ProjectionValues.str
                price = ProjectionValues.f64
            }
            val criteria = ProductCriteria().withProjection(projection).withOrderBy(ProductCriteria.OrderBy.NAME_A_TO_Z)
            products.fetch(criteria, limit = limit).mapNotNull { product ->
                ProductItem(product.id ?: return@mapNotNull null, product.name.orEmpty(), product.price ?: 0.0)
            }
        }
        on(ProductQuery) { action ->
            val projection = Product().apply {
                id = ProjectionValues.i64
                name = ProjectionValues.str
                price = ProjectionValues.f64
                description = ProjectionValues.str
            }
            val product = products.fetchById(action.productId, projection) ?: throw ApiException(ProductStructs.Error.NOT_FOUND)
            ProductItem(action.productId, product.name.orEmpty(), product.price ?: 0.0, product.description)
        }
        on(ProductPricesQuery) { action ->
            val ids = action.productIds.toSet()
            if (ids.size > RowCap.MAX_ROWS) throw ApiException(Api.Error.INVALID_INPUT, "At most ${RowCap.MAX_ROWS} products at once")
            if (ids.isEmpty()) return@on emptyList()
            val projection = Product().apply {
                id = ProjectionValues.i64
                price = ProjectionValues.f64
            }
            val criteria = ProductCriteria().withProjection(projection).productId.isIn(ids)
            products.fetch(criteria, limit = ids.size).mapNotNull { product ->
                ProductPrice(product.id ?: return@mapNotNull null, product.price ?: return@mapNotNull null)
            }
        }
        on(ProductImageQuery) { action ->
            try {
                products.fetchImage(action.productId)
            } catch (_: NotFoundException) {
                null
            } ?: throw ApiException(ProductStructs.Error.NOT_FOUND, "Product ${action.productId} has no image")
        }
    }
}
