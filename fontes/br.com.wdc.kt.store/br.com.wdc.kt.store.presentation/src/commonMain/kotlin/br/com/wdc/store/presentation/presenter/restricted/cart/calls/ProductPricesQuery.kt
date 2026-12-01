package br.com.wdc.store.presentation.presenter.restricted.cart.calls

import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.framework.domain.resource.ResourceQuery
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.product.ProductRepository

/**
 * What each of [productIds] costs now, by product id, in one read. A product that no longer exists is not in the
 * answer.
 */
class ProductPricesQuery(private val productIds: Collection<Long>) : ResourceQuery<Map<Long, Double>>() {

    private val productRepo: ProductRepository get() = ProductRepository.BEAN.get()

    override suspend fun run(): Map<Long, Double> {
        val ids = productIds.toSet()
        if (ids.isEmpty()) return emptyMap()
        val projection = Product().apply {
            id = ProjectionValues.i64
            price = ProjectionValues.f64
        }
        val criteria = ProductCriteria().withProjection(projection).productId.isIn(ids)
        val products = productRepo.fetch(criteria, limit = ids.size)
        val prices = LinkedHashMap<Long, Double>()
        for (product in products) {
            prices[product.id ?: continue] = product.price ?: continue
        }
        return prices
    }
}
