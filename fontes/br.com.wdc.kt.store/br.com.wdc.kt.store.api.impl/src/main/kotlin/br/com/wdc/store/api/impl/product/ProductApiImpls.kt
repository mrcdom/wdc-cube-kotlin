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
    internal class ProductPriceUpdateImpl(context: ApiContext<StoreCaller>) : ApiCall<ProductPriceUpdate, ProductItem> {

        init {
            context.requireRole(ProductPriceUpdate.ROLES)
        }

        private val products by lazy { ProductRepository.BEAN.get() }

        override suspend fun run(action: ProductPriceUpdate): ProductItem {
            if (!isValid(action.price)) throw ApiException(ProductStructs.Error.INVALID_PRICE)
            val changed = products.update(
                Product().apply { id = action.productId; price = action.price },
                null,
                Product().apply { price = PV.f64 },
            )
            if (!changed) throw ApiException(ProductStructs.Error.NOT_FOUND)
            return products.itemOf(action.productId)
        }

        companion object {
            /** Whether [price] may be a product's: more than zero, at most [ProductPriceUpdate.MAX_PRICE], in whole cents. */
            fun isValid(price: Double): Boolean {
                if (!price.isFinite() || price <= 0.0 || price > ProductPriceUpdate.MAX_PRICE) return false
                // whole cents exactly: the price is the double nearest to some number of cents over 100, which is the
                // double a text such as "0.29" reads as, and no fraction of a cent is let through by a tolerance
                return kotlin.math.round(price * 100) / 100 == price
            }
        }
    }

    /**
     * A product's new image, for the roles that may change it, reporting each step: the image is judged by its bytes,
     * never by a name or a type the client gives.
     */
    internal class ProductImageUpdateImpl(private val context: ApiContext<StoreCaller>) :
        ApiCall<ProductImageUpdate, Unit> {

        init {
            context.requireRole(ProductImageUpdate.ROLES)
        }

        private val products by lazy { ProductRepository.BEAN.get() }

        override suspend fun run(action: ProductImageUpdate) {
            val progress = context.progress(action)
            progress.report(ProductImageUpdate.Step.CHECKING)
            if (!isValid(action.image)) throw ApiException(ProductStructs.Error.INVALID_IMAGE)
            progress.report(ProductImageUpdate.Step.SAVING)
            if (!products.updateImage(action.productId, action.image)) throw ApiException(ProductStructs.Error.NOT_FOUND)
        }

        companion object {
            /** Whether [image] may be a product's: at most [ProductImageUpdate.MAX_IMAGE] bytes, and a PNG or a JPEG by its first bytes. */
            fun isValid(image: ByteArray): Boolean {
                if (image.size < 4 || image.size > ProductImageUpdate.MAX_IMAGE) return false
                return isPng(image) || isJpeg(image)
            }

            private fun isPng(b: ByteArray): Boolean =
                b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte()

            private fun isJpeg(b: ByteArray): Boolean = b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte()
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
