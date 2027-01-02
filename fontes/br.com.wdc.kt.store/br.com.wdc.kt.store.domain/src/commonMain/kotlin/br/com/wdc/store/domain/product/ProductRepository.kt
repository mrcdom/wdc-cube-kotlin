package br.com.wdc.store.domain.product

import br.com.wdc.framework.commons.util.AtomicRef
import br.com.wdc.framework.domain.projection.PV
import br.com.wdc.framework.domain.repository.Repository

interface ProductRepository : Repository<Product, ProductCriteria, Long> {

    /** All fields except the image. */
    override fun ownFieldsProjection(): Product {
        return Product().apply {
            id = PV.i64
            name = PV.str
            price = PV.f64
            description = PV.str
        }
    }

    override suspend fun fetchById(id: Long, projection: Product?): Product? =
        fetch(ProductCriteria().withProductId(id).withProjection(projection ?: ownFieldsProjection()), 0, 1).firstOrNull()

    /**
     * The product's image, or `null` if it has none; with [size], scaled to that many pixels on its longer side (one
     * already within it as it is), from 1. A nonexistent product is an error. The repository keeps what it read, the
     * original and each size, until the image changes.
     */
    suspend fun fetchImage(productId: Long, size: Int? = null): ByteArray?

    suspend fun updateImage(productId: Long, image: ByteArray): Boolean

    companion object {
        val BEAN = AtomicRef<ProductRepository>()
    }
}
