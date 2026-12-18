package br.com.wdc.store.persistence.action

import br.com.wdc.framework.domain.action.ActionException
import br.com.wdc.framework.domain.action.ActionInvoker
import br.com.wdc.framework.domain.action.ActionRegistry
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.framework.domain.repository.RowCap
import br.com.wdc.store.domain.StoreTransactions
import br.com.wdc.store.domain.action.Checkout
import br.com.wdc.store.domain.action.PageRequest
import br.com.wdc.store.domain.action.ProductDetails
import br.com.wdc.store.domain.action.ProductPrice
import br.com.wdc.store.domain.action.ProductSummary
import br.com.wdc.store.domain.action.PurchasePage
import br.com.wdc.store.domain.action.PurchaseSummary
import br.com.wdc.store.domain.action.Receipt
import br.com.wdc.store.domain.action.ReceiptLine
import br.com.wdc.store.domain.action.StoreActions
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
 * What the server does for each of [StoreActions]: the only code that reaches the repositories on the presentation's
 * behalf. The caller is the user's id, from the session (inside the server) or the token (over HTTP); each action
 * reads and writes only what is the caller's, and decides itself which rows and which fields it reads.
 *
 * The repositories check nothing (inside the server they return everything): the rule of each use is here, written
 * for that use.
 */
object StoreActionHandlers {

    /** The handlers of every action of [StoreActions], none missing and none more. */
    fun registry(): ActionRegistry<Long> = ActionRegistry<Long>().apply {
        on(StoreActions.products) { products() }
        on(StoreActions.product) { productId -> product(productId) }
        on(StoreActions.prices) { productIds -> prices(productIds) }
        on(StoreActions.purchases) { request -> purchases(requireCaller(), request) }
        on(StoreActions.receipt) { purchaseId -> receipt(requireCaller(), purchaseId) }
        on(StoreActions.checkout) { request -> checkout(requireCaller(), request) }
        requireExactly(StoreActions.ALL)
    }

    /**
     * Runs the actions: a command in one transaction of the persistence's [StoreTransactions] — the same service the
     * REST API's writes use, so an action called over HTTP and one called inside the server are one and the same. One
     * for the process: it holds no state of its own, and reads the service on each command.
     */
    val invoker: ActionInvoker<Long> by lazy { ActionInvoker(registry()) { StoreTransactions.BEAN.getOrNull() } }

    private val productRepo: ProductRepository get() = ProductRepository.BEAN.get()
    private val purchaseRepo: PurchaseRepository get() = PurchaseRepository.BEAN.get()

    private suspend fun products(): List<ProductSummary> {
        val projection = Product().apply {
            id = ProjectionValues.i64
            name = ProjectionValues.str
            price = ProjectionValues.f64
        }
        val criteria = ProductCriteria().withProjection(projection).withOrderBy(ProductCriteria.OrderBy.NAME_A_TO_Z)
        return productRepo.fetch(criteria, limit = RowCap.MAX_ROWS).mapNotNull { product ->
            ProductSummary(product.id ?: return@mapNotNull null, product.name.orEmpty(), product.price ?: 0.0)
        }
    }

    private suspend fun product(productId: Long): ProductDetails {
        val projection = Product().apply {
            id = ProjectionValues.i64
            name = ProjectionValues.str
            price = ProjectionValues.f64
            description = ProjectionValues.str
        }
        val product = productRepo.fetchById(productId, projection)
            ?: throw ActionException(StoreActions.ProductNotFound, "Product $productId does not exist")
        return ProductDetails(productId, product.name.orEmpty(), product.price ?: 0.0, product.description)
    }

    private suspend fun prices(productIds: List<Long>): List<ProductPrice> {
        val ids = productIds.toSet()
        if (ids.isEmpty()) return emptyList()
        if (ids.size > RowCap.MAX_ROWS) throw InvalidRequestException("At most ${RowCap.MAX_ROWS} products at once")
        val projection = Product().apply {
            id = ProjectionValues.i64
            price = ProjectionValues.f64
        }
        val criteria = ProductCriteria().withProjection(projection).productId.isIn(ids)
        return productRepo.fetch(criteria, limit = ids.size).mapNotNull { product ->
            ProductPrice(product.id ?: return@mapNotNull null, product.price ?: return@mapNotNull null)
        }
    }

    private suspend fun purchases(userId: Long, request: PageRequest): PurchasePage {
        RowCap.checkPage(request.page, request.pageSize)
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
        val page = purchaseRepo.fetchPage(criteria, request.page, request.pageSize)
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

    private suspend fun receipt(userId: Long, purchaseId: Long): Receipt? {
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
        val purchase = purchaseRepo.fetch(criteria, limit = 1).firstOrNull() ?: return null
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

    private suspend fun checkout(userId: Long, checkout: Checkout): Long {
        val lines = checkout.lines
        if (!Checkout.ID.matches(checkout.checkoutId)) {
            throw ActionException(StoreActions.InvalidCartItem, "A checkout id is 1 to 64 letters, digits, '-' or '_'")
        }
        // the same checkout again (its answer was lost): the purchase it made, and nothing bought twice
        PurchaseRepositoryImpl.idOfCheckout(userId, checkout.checkoutId)?.let { return it }
        if (lines.isEmpty() || lines.size > PurchaseRepository.MAX_ITEMS || lines.any { it.quantity < 1 }) {
            throw ActionException(StoreActions.InvalidCartItem, "A purchase has 1 to ${PurchaseRepository.MAX_ITEMS} lines, each of at least 1 unit")
        }
        val productIds = lines.map { it.productId }.toSet()
        val existing = productRepo.count(ProductCriteria().productId.isIn(productIds))
        if (existing != productIds.size) {
            throw ActionException(StoreActions.ProductNotFound, "A product of the purchase does not exist")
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
        check(purchaseRepo.insert(purchase)) { "Purchase not recorded" }
        val purchaseId = purchase.id!!
        PurchaseRepositoryImpl.recordCheckout(purchaseId, checkout.checkoutId)
        return purchaseId
    }
}
