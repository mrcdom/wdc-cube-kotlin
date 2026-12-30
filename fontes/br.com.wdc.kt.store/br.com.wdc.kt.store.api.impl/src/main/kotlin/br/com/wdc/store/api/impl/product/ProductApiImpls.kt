package br.com.wdc.store.api.impl.product

import br.com.wdc.store.api.impl.StoreCaller
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.server.ApiRegistry
import br.com.wdc.framework.api.server.requireRole
import br.com.wdc.framework.domain.projection.ProjectionValues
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
 * Each reads only the fields its answer has.
 */
object ProductApiImpls {

    private val products: ProductRepository get() = ProductRepository.BEAN.get()

    fun register(registry: ApiRegistry<StoreCaller>) = with(registry) {
        register(ProductListQuery) { action ->
            val limit = action.limit ?: RowCap.MAX_ROWS
            if (limit !in 1..RowCap.MAX_ROWS) throw ApiException(Api.Error.INVALID_INPUT, "limit from 1 to ${RowCap.MAX_ROWS}")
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
        register(ProductQuery) { action -> productOf(action.productId) }
        register(ProductPriceUpdate) { action ->
            // the role first: a user who may not change prices learns nothing about the products either
            requireRole(ProductPriceUpdate.ROLES)
            if (!ProductPriceUpdate.isValid(action.price)) throw ApiException(ProductStructs.Error.INVALID_PRICE)
            val changed = products.update(
                Product().apply { id = action.productId; price = action.price },
                null,
                Product().apply { price = ProjectionValues.f64 },
            )
            if (!changed) throw ApiException(ProductStructs.Error.NOT_FOUND)
            productOf(action.productId)
        }
        register(ProductImageUpdate) { action ->
            // the role first: a user who may not change images learns nothing about the products either; the image is
            // judged by its bytes, never by a name or a type the client gives
            requireRole(ProductImageUpdate.ROLES)
            val progress = progress(action)
            progress.report(ProductImageUpdate.Step.CHECKING)
            if (!ProductImageUpdate.isValid(action.image)) throw ApiException(ProductStructs.Error.INVALID_IMAGE)
            progress.report(ProductImageUpdate.Step.SAVING)
            if (!products.updateImage(action.productId, action.image)) throw ApiException(ProductStructs.Error.NOT_FOUND)
        }
        register(ProductPricesQuery) { action ->
            val ids = action.productIds.toSet()
            if (ids.size > RowCap.MAX_ROWS) throw ApiException(Api.Error.INVALID_INPUT, "At most ${RowCap.MAX_ROWS} products")
            if (ids.isEmpty()) return@register emptyList()
            val projection = Product().apply {
                id = ProjectionValues.i64
                price = ProjectionValues.f64
            }
            val criteria = ProductCriteria().withProjection(projection).productId.isIn(ids)
            products.fetch(criteria, limit = ids.size).mapNotNull { product ->
                ProductPrice(product.id ?: return@mapNotNull null, product.price ?: return@mapNotNull null)
            }
        }
    }

    /** A product as a screen shows it, with its description; `product.NOT_FOUND` when there is none. */
    private suspend fun productOf(productId: Long): ProductItem {
        val projection = Product().apply {
            id = ProjectionValues.i64
            name = ProjectionValues.str
            price = ProjectionValues.f64
            description = ProjectionValues.str
        }
        val product = products.fetchById(productId, projection) ?: throw ApiException(ProductStructs.Error.NOT_FOUND)
        return ProductItem(productId, product.name.orEmpty(), product.price ?: 0.0, product.description)
    }
}
