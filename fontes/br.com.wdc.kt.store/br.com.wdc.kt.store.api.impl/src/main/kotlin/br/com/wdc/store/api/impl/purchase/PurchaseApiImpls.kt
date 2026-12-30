package br.com.wdc.store.api.impl.purchase

import br.com.wdc.store.api.impl.StoreCaller
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.server.ApiContext
import br.com.wdc.framework.api.server.ApiCall
import br.com.wdc.framework.api.server.ApiRegistry
import br.com.wdc.framework.domain.projection.PV
import br.com.wdc.framework.domain.repository.RowCap
import br.com.wdc.store.api.purchase.PurchaseCreate
import br.com.wdc.store.api.purchase.PurchaseCreate.Checkout
import br.com.wdc.store.api.purchase.PurchaseCreate.PurchaseLine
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
import br.com.wdc.framework.api.Api

/**
 * The purchases' actions, each for the caller only: the user comes from the session, never from the request, so
 * someone else's purchase is one that does not exist. Each call has its implementation, which keeps the caller and
 * the repositories it reaches, each read from its holder on first use, after the request's checks.
 */
object PurchaseApiImpls {

    fun register(registry: ApiRegistry<StoreCaller>) = with(registry) {
        register(PurchasesPageQuery, ::PurchasesPageQueryImpl)
        register(ReceiptQuery, ::ReceiptQueryImpl)
        register(PurchaseCreate, ::PurchaseCreateImpl)
    }

    /** A page of the caller's purchases, the most recent first, each with its total and the names of its products. */
    private class PurchasesPageQueryImpl(context: ApiContext<StoreCaller>) : ApiCall<PurchasesPageQuery, PurchasePage> {

        private val userId = context.requireCaller().userId
        private val purchases by lazy { PurchaseRepository.BEAN.get() }

        override suspend fun run(action: PurchasesPageQuery): PurchasePage {
            if (action.page < 1 || action.pageSize !in 1..RowCap.MAX_ROWS) {
                throw ApiException(Api.Error.INVALID_INPUT, "page from 1, pageSize from 1 to ${RowCap.MAX_ROWS}")
            }
            val criteria = PurchaseCriteria()
                .withUserId(userId)
                .withProjection(projection())
                .withOrderBy(PurchaseCriteria.OrderBy.MOST_RECENT_PURCHASE_FIRST)
            // the action counts as a person does, from 1; the repository's page is an offset, from 0
            val page = purchases.fetchPage(criteria, action.page - 1, action.pageSize)
            return PurchasePage(page.items.mapNotNull(::summaryOf), page.page + 1, page.totalPages, page.totalItems)
        }

        private fun projection(): Purchase {
            val product = Product().apply { name = PV.str }
            val item = PurchaseItem().apply {
                price = PV.f64
                amount = PV.i32
                this.product = product
            }
            return Purchase().apply {
                id = PV.i64
                buyDate = PV.instant
                items = PV.singletonList(item, PurchaseItemCriteria(), limit = PurchaseRepository.MAX_ITEMS)
            }
        }

        private fun summaryOf(purchase: Purchase): PurchaseSummary? {
            val items = purchase.items.orEmpty()
            return PurchaseSummary(
                id = purchase.id ?: return null,
                purchasedAt = purchase.buyDate?.toEpochMilliseconds() ?: 0L,
                total = items.sumOf { (it.price ?: 0.0) * (it.amount ?: 0) },
                productNames = items.mapNotNull { it.product?.name?.takeIf(String::isNotBlank) },
            )
        }
    }

    /** The receipt of one of the caller's purchases: someone else's is `purchase.NOT_FOUND`. */
    private class ReceiptQueryImpl(context: ApiContext<StoreCaller>) : ApiCall<ReceiptQuery, Receipt> {

        private val userId = context.requireCaller().userId
        private val purchases by lazy { PurchaseRepository.BEAN.get() }

        override suspend fun run(action: ReceiptQuery): Receipt {
            // the id arrives from the client, the user from the session: someone else's purchase is one that does not
            // exist
            val criteria = PurchaseCriteria()
                .withPurchaseId(action.purchaseId)
                .withUserId(userId)
                .withProjection(projection())
            val purchase = purchases.fetch(criteria, limit = 1).firstOrNull()
                ?: throw ApiException(PurchaseStructs.Error.NOT_FOUND)
            val lines = purchase.items.orEmpty()
                .map { ReceiptLine(it.id ?: 0L, it.product?.name, it.price ?: 0.0, it.amount ?: 0) }
                .sortedBy { it.id }
            return Receipt(
                purchaseId = purchase.id ?: action.purchaseId,
                purchasedAt = purchase.buyDate?.toEpochMilliseconds() ?: 0L,
                total = lines.sumOf { it.price * it.quantity },
                lines = lines,
            )
        }

        private fun projection(): Purchase {
            val product = Product().apply { name = PV.str }
            val item = PurchaseItem().apply {
                id = PV.i64
                price = PV.f64
                amount = PV.i32
                this.product = product
            }
            return Purchase().apply {
                id = PV.i64
                buyDate = PV.instant
                items = PV.singletonList(item, PurchaseItemCriteria(), limit = PurchaseRepository.MAX_ITEMS)
            }
        }
    }

    /**
     * The checkout: its id and its lines checked, every product there, and the purchase recorded without a date or
     * prices, which the repository gives it. The same checkout again answers the purchase it made.
     */
    private class PurchaseCreateImpl(context: ApiContext<StoreCaller>) : ApiCall<PurchaseCreate, Long> {

        private val userId = context.requireCaller().userId
        private val products by lazy { ProductRepository.BEAN.get() }
        private val purchases by lazy { PurchaseRepository.BEAN.get() }

        override suspend fun run(action: PurchaseCreate): Long {
            val checkout = action.checkout
            if (!Checkout.ID.matches(checkout.checkoutId)) {
                throw ApiException(Api.Error.INVALID_INPUT, "checkoutId is 1 to 64 letters, digits, '-' or '_'")
            }
            // the same checkout again (its answer was lost): the purchase it made, and nothing bought twice
            purchases.idOfCheckout(userId, checkout.checkoutId)?.let { return it }
            requireLines(checkout.lines)
            requireProducts(checkout.lines)
            // a copy of this checkout recorded meanwhile, by another transaction, is the purchase
            return purchases.insertForCheckout(purchaseOf(checkout.lines), checkout.checkoutId)
        }

        private fun requireLines(lines: List<PurchaseLine>) {
            if (lines.isEmpty() || lines.size > PurchaseRepository.MAX_ITEMS || lines.any { it.quantity < 1 }) {
                throw ApiException(PurchaseStructs.Error.INVALID_ITEM)
            }
        }

        private suspend fun requireProducts(lines: List<PurchaseLine>) {
            val productIds = lines.map { it.productId }.toSet()
            if (products.count(ProductCriteria().withProductId { it.isIn(productIds) }) != productIds.size) {
                throw ApiException(PurchaseStructs.Error.PRODUCT_NOT_FOUND)
            }
        }

        /** No date and no prices: the repository dates the purchase and prices each item when it records them. */
        private fun purchaseOf(lines: List<PurchaseLine>): Purchase {
            // built without apply: inside it, Purchase's own fields would shadow this class's
            val purchase = Purchase()
            purchase.user = User().also { it.id = userId }
            purchase.items = lines.mapTo(ArrayList()) { line ->
                PurchaseItem().also {
                    it.product = Product().also { product -> product.id = line.productId }
                    it.amount = line.quantity
                }
            }
            return purchase
        }
    }
}
