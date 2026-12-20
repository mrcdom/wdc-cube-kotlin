package br.com.wdc.store.api.impl.purchase

import br.com.wdc.store.api.impl.StoreCaller
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.server.ApiRegistry
import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.framework.domain.repository.RowCap
import br.com.wdc.store.api.purchase.PurchaseCreate
import br.com.wdc.store.api.purchase.PurchaseCreate.Checkout
import br.com.wdc.store.api.purchase.PurchaseStructs
import br.com.wdc.store.api.purchase.PurchasesPageQuery
import br.com.wdc.store.api.purchase.PurchasesPageQuery.PurchasePage
import br.com.wdc.store.api.purchase.PurchasesPageQuery.PurchaseSummary
import br.com.wdc.store.api.purchase.ReceiptQuery
import br.com.wdc.store.api.purchase.ReceiptQuery.Receipt
import br.com.wdc.store.api.purchase.ReceiptQuery.ReceiptLine
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.product.ProductRepository
import br.com.wdc.store.domain.purchase.Purchase
import br.com.wdc.store.domain.purchase.PurchaseCriteria
import br.com.wdc.store.domain.purchase.PurchaseRepository
import br.com.wdc.store.domain.purchaseitem.PurchaseItem
import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.persistence.repository.purchase.PurchaseRepositoryImpl

/**
 * The purchases' actions, each for the caller only: the user comes from the session, never from the request, so
 * someone else's purchase is one that does not exist.
 */
object PurchaseApiImpls {

    private val products: ProductRepository get() = ProductRepository.BEAN.get()
    private val purchases: PurchaseRepository get() = PurchaseRepository.BEAN.get()

    fun register(registry: ApiRegistry<StoreCaller>) = with(registry) {
        on(PurchasesPageQuery) { action -> page(requireCaller().userId, action) }
        on(ReceiptQuery) { action -> receipt(requireCaller().userId, action.purchaseId) }
        on(PurchaseCreate) { action -> create(requireCaller().userId, action.checkout) }
    }

    private suspend fun page(userId: Long, action: PurchasesPageQuery): PurchasePage {
        RowCap.checkPage(action.page, action.pageSize)
        val product = Product().apply { name = ProjectionValues.str }
        val item = PurchaseItem().apply {
            price = ProjectionValues.f64
            amount = ProjectionValues.i32
            this.product = product
        }
        val projection = Purchase().apply {
            id = ProjectionValues.i64
            buyDate = ProjectionValues.instant
            items = ProjectionValues.singletonList(item, PurchaseItemCriteria(), limit = PurchaseRepository.MAX_ITEMS)
        }
        val criteria = PurchaseCriteria()
            .withUserId(userId)
            .withProjection(projection)
            .withOrderBy(PurchaseCriteria.OrderBy.MOST_RECENT_PURCHASE_FIRST)
        val page = purchases.fetchPage(criteria, action.page, action.pageSize)
        val summaries = page.items.mapNotNull { purchase ->
            val items = purchase.items.orEmpty()
            PurchaseSummary(
                id = purchase.id ?: return@mapNotNull null,
                purchasedAt = purchase.buyDate?.toEpochMilliseconds() ?: 0L,
                total = items.sumOf { (it.price ?: 0.0) * (it.amount ?: 0) },
                productNames = items.mapNotNull { it.product?.name?.takeIf(String::isNotBlank) },
            )
        }
        return PurchasePage(summaries, page.page, page.totalPages, page.totalItems)
    }

    private suspend fun receipt(userId: Long, purchaseId: Long): Receipt {
        val product = Product().apply { name = ProjectionValues.str }
        val item = PurchaseItem().apply {
            id = ProjectionValues.i64
            price = ProjectionValues.f64
            amount = ProjectionValues.i32
            this.product = product
        }
        val projection = Purchase().apply {
            id = ProjectionValues.i64
            buyDate = ProjectionValues.instant
            items = ProjectionValues.singletonList(item, PurchaseItemCriteria(), limit = PurchaseRepository.MAX_ITEMS)
        }
        // the id arrives from the client, the user from the session: someone else's purchase is one that does not exist
        val criteria = PurchaseCriteria().withPurchaseId(purchaseId).withUserId(userId).withProjection(projection)
        val purchase = purchases.fetch(criteria, limit = 1).firstOrNull()
            ?: throw ApiException(PurchaseStructs.Error.NOT_FOUND, "Purchase $purchaseId does not exist")
        val lines = purchase.items.orEmpty()
            .map { ReceiptLine(it.id ?: 0L, it.product?.name, it.price ?: 0.0, it.amount ?: 0) }
            .sortedBy { it.id }
        return Receipt(
            purchaseId = purchase.id ?: purchaseId,
            purchasedAt = purchase.buyDate?.toEpochMilliseconds() ?: 0L,
            total = lines.sumOf { it.price * it.quantity },
            lines = lines,
        )
    }

    private suspend fun create(userId: Long, checkout: Checkout): Long {
        val lines = checkout.lines
        if (!Checkout.ID.matches(checkout.checkoutId)) {
            throw ApiException(PurchaseStructs.Error.INVALID_ITEM, "A checkout id is 1 to 64 letters, digits, '-' or '_'")
        }
        // the same checkout again (its answer was lost): the purchase it made, and nothing bought twice
        PurchaseRepositoryImpl.idOfCheckout(userId, checkout.checkoutId)?.let { return it }
        if (lines.isEmpty() || lines.size > PurchaseRepository.MAX_ITEMS || lines.any { it.quantity < 1 }) {
            throw ApiException(PurchaseStructs.Error.INVALID_ITEM, "A purchase has 1 to ${PurchaseRepository.MAX_ITEMS} lines, each of at least 1 unit")
        }
        val productIds = lines.map { it.productId }.toSet()
        if (products.count(ProductCriteria().productId.isIn(productIds)) != productIds.size) {
            throw ApiException(PurchaseStructs.Error.PRODUCT_NOT_FOUND)
        }
        // built without apply: inside it, Purchase's own fields would shadow this function's
        val purchase = Purchase()
        purchase.user = User().also { it.id = userId }
        // no date and no prices: the repository dates the purchase and prices each item when it records them
        purchase.items = lines.mapTo(ArrayList()) { line ->
            PurchaseItem().also {
                it.product = Product().also { product -> product.id = line.productId }
                it.amount = line.quantity
            }
        }
        check(purchases.insert(purchase)) { "Purchase not recorded" }
        val purchaseId = purchase.id!!
        PurchaseRepositoryImpl.recordCheckout(purchaseId, checkout.checkoutId)
        return purchaseId
    }
}
