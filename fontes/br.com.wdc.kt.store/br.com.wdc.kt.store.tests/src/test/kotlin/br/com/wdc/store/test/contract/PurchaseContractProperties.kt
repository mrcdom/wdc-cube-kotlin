package br.com.wdc.store.test.contract

import br.com.wdc.framework.domain.projection.ProjectionList
import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.store.domain.product.Product
import br.com.wdc.store.domain.product.ProductCriteria
import br.com.wdc.store.domain.product.ProductRepository
import br.com.wdc.store.domain.purchase.Purchase
import br.com.wdc.store.domain.purchase.PurchaseCriteria
import br.com.wdc.store.domain.purchase.PurchaseRepository
import br.com.wdc.store.domain.purchaseitem.PurchaseItem
import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria
import br.com.wdc.store.domain.purchaseitem.PurchaseItemRepository
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.domain.user.UserCriteria
import br.com.wdc.store.domain.user.UserRepository
import br.com.wdc.store.test.contract.ContractRun.Companion.text
import br.com.wdc.store.test.contract.Gen.Ref
import br.com.wdc.store.test.contract.Gen.label
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.choose
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * The purchase and purchase item repositories answer the same through the REST API as they do in process (see
 * [ProductContractProperties]): purchases and their items written, changed, deleted and read in every order.
 */
class PurchaseContractProperties {


    /** The repositories of one side, and the ids each kind of row appeared with. */
    private class Side(
        val purchases: PurchaseRepository,
        val items: PurchaseItemRepository,
        val userIds: List<Long>,
        val productIds: List<Long>,
    ) {
        val purchaseIds = ArrayList<Long>()
        val itemIds = ArrayList<Long>()
    }

    @Test
    fun inProcessAndThroughRest_theRepositoriesAnswerTheSame() {
        runBlocking {
            checkAll(PropTestConfig(iterations = Gen.TRIES), operations) { ops ->
                env.resetDatabase()
                val local = run(ContractRun.local(), PurchaseRepository.BEAN.get(), PurchaseItemRepository.BEAN.get(), ops)
                env.resetDatabase()
                val rest = run(ContractRun.rest(), env.purchaseRepo, env.purchaseItemRepo, ops)
                ContractRun.assertAgree(local, rest)
            }
        }
    }

    private suspend fun run(run: ContractRun, purchases: PurchaseRepository, items: PurchaseItemRepository, operations: List<Op>): ContractRun {
        // users and products are read on the server: their ids are the same on both sides after the reset
        val userIds = UserRepository.BEAN.get().fetch(UserCriteria().withOrderBy(UserCriteria.OrderBy.OLDEST_FIRST)).map { it.id!! }
        val productIds = ProductRepository.BEAN.get().fetch(ProductCriteria().withOrderBy(ProductCriteria.OrderBy.OLDEST_FIRST)).map { it.id!! }
        val side = Side(purchases, items, userIds, productIds)
        purchases.fetch(PurchaseCriteria().withOrderBy(PurchaseCriteria.OrderBy.OLDEST_FIRST)).mapTo(side.purchaseIds) { it.id!! }
        items.fetch(PurchaseItemCriteria().withOrderBy(PurchaseItemCriteria.OrderBy.OLDEST_FIRST)).mapTo(side.itemIds) { it.id!! }

        for (op in operations) run.record(op.toString()) { op.apply(side) }
        run.record("final purchases") {
            purchases.fetch(PurchaseCriteria().withOrderBy(PurchaseCriteria.OrderBy.OLDEST_FIRST).withProjection(deepPurchase()))
                .joinToString("\n    ") { render(it, side) }
        }
        run.record("final items") {
            items.fetch(PurchaseItemCriteria().withOrderBy(PurchaseItemCriteria.OrderBy.OLDEST_FIRST).withProjection(deepItem()))
                .joinToString("\n    ") { render(it, side) }
        }
        return run
    }

    // :: Operations

    private sealed interface Op {
        suspend fun apply(side: Side): String
    }

    private enum class UpdateMode { ONLY_VALUES, AGAINST_OLD_STATE, WITH_PROJECTION }

    private data class InsertPurchase(val user: Ref?, val buyDate: Instant?) : Op {
        override suspend fun apply(side: Side): String {
            val purchase = Purchase().also { p ->
                p.buyDate = buyDate
                p.user = user?.let { ref -> User().also { it.id = ref.resolve(side.userIds) } }
            }
            val ok = side.purchases.insert(purchase)
            if (ok) purchase.id?.let(side.purchaseIds::add)
            return "$ok id=${label(purchase.id, side.purchaseIds)}"
        }
    }

    private data class UpdatePurchase(val ref: Ref, val user: Ref?, val buyDate: Instant?, val mode: UpdateMode, val mask: Int) : Op {
        override suspend fun apply(side: Side): String {
            val id = ref.resolve(side.purchaseIds)
            val purchase = Purchase().also { p ->
                p.id = id
                p.buyDate = buyDate
                p.user = user?.let { r -> User().also { it.id = r.resolve(side.userIds) } }
            }
            val repo = side.purchases
            val pv = ProjectionValues
            return when (mode) {
                UpdateMode.ONLY_VALUES -> repo.update(purchase).toString()
                UpdateMode.AGAINST_OLD_STATE -> repo.update(purchase, id?.let { repo.fetchById(it, null) }).toString()
                UpdateMode.WITH_PROJECTION -> repo.update(
                    purchase, null,
                    Purchase().also {
                        it.id = if (mask and 1 != 0) pv.i64 else null
                        it.buyDate = if (mask and 2 != 0) pv.instant else null
                        it.user = if (mask and 4 != 0) User().also { u -> u.id = pv.i64 } else null
                    },
                ).toString()
            }
        }
    }

    private enum class PurchaseKey { PURCHASE_ID, USER_ID, PRODUCT_ID }

    private data class DeletePurchases(val key: PurchaseKey, val ref: Ref) : Op {
        override suspend fun apply(side: Side): String {
            val c = PurchaseCriteria()
            when (key) {
                PurchaseKey.PURCHASE_ID -> c.withPurchaseId(ref.resolve(side.purchaseIds))
                PurchaseKey.USER_ID -> c.withUserId(ref.resolve(side.userIds))
                PurchaseKey.PRODUCT_ID -> c.withProductId(ref.resolve(side.productIds))
            }
            return side.purchases.delete(c).toString()
        }
    }

    private fun newItem(side: Side, id: Long?, purchase: Ref?, product: Ref?, amount: Int?, price: Double?) = PurchaseItem().also { item ->
        item.id = id
        item.amount = amount
        item.price = price
        item.purchase = purchase?.let { r -> Purchase().also { it.id = r.resolve(side.purchaseIds) } }
        item.product = product?.let { r -> Product().also { it.id = r.resolve(side.productIds) } }
    }

    private inner class InsertItem(val purchase: Ref?, val product: Ref?, val amount: Int?, val price: Double?) : Op {
        override suspend fun apply(side: Side): String {
            val item = newItem(side, null, purchase, product, amount, price)
            val ok = side.items.insert(item)
            if (ok) item.id?.let(side.itemIds::add)
            return "$ok id=${label(item.id, side.itemIds)}"
        }

        override fun toString() = "InsertItem(purchase=$purchase, product=$product, amount=$amount, price=$price)"
    }

    private inner class UpdateItem(
        val ref: Ref, val purchase: Ref?, val product: Ref?, val amount: Int?, val price: Double?, val mode: UpdateMode, val mask: Int,
    ) : Op {
        override suspend fun apply(side: Side): String {
            val id = ref.resolve(side.itemIds)
            val item = newItem(side, id, purchase, product, amount, price)
            val repo = side.items
            val pv = ProjectionValues
            return when (mode) {
                UpdateMode.ONLY_VALUES -> repo.update(item).toString()
                UpdateMode.AGAINST_OLD_STATE -> repo.update(item, id?.let { repo.fetchById(it, null) }).toString()
                UpdateMode.WITH_PROJECTION -> repo.update(
                    item, null,
                    PurchaseItem().also {
                        it.id = if (mask and 1 != 0) pv.i64 else null
                        it.amount = if (mask and 2 != 0) pv.i32 else null
                        it.price = if (mask and 4 != 0) pv.f64 else null
                        it.purchase = if (mask and 8 != 0) Purchase().also { p -> p.id = pv.i64 } else null
                        it.product = if (mask and 16 != 0) Product().also { p -> p.id = pv.i64 } else null
                    },
                ).toString()
            }
        }

        override fun toString() =
            "UpdateItem(ref=$ref, purchase=$purchase, product=$product, amount=$amount, price=$price, mode=$mode, mask=$mask)"
    }

    private enum class ItemKey { ITEM_ID, PURCHASE_ID, PRODUCT_ID, USER_ID }

    companion object {
        private val env = RestTestEnvironment("wedocode-store-contract-purchase")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        private fun itemCriteria(key: ItemKey, ref: Ref, side: Side): PurchaseItemCriteria {
            val c = PurchaseItemCriteria()
            when (key) {
                ItemKey.ITEM_ID -> c.withPurchaseItemId(ref.resolve(side.itemIds))
                ItemKey.PURCHASE_ID -> c.withPurchaseId(ref.resolve(side.purchaseIds))
                ItemKey.PRODUCT_ID -> c.withProductId(ref.resolve(side.productIds))
                ItemKey.USER_ID -> c.withUserId(ref.resolve(side.userIds))
            }
            return c
        }

        private fun render(p: Purchase, side: Side): String {
            val items = p.items?.map { render(it, side) }?.toString() ?: "null"
            val user = p.user?.let { label(it.id, side.userIds) + "/" + text(it.name) } ?: "null"
            return "Purchase{id=${label(p.id, side.purchaseIds)}, buyDate=${dateOf(p.buyDate)}, user=$user, items=$items}"
        }

        private fun render(i: PurchaseItem, side: Side): String {
            val purchase = i.purchase?.let { label(it.id, side.purchaseIds) } ?: "null"
            val product = i.product?.let { label(it.id, side.productIds) + "/" + text(it.name) } ?: "null"
            return "Item{id=${label(i.id, side.itemIds)}, amount=${i.amount}, price=${i.price}, purchase=$purchase, product=$product}"
        }
    }

    private data class DeleteItems(val key: ItemKey, val ref: Ref) : Op {
        override suspend fun apply(side: Side): String = side.items.delete(itemCriteria(key, ref, side)).toString()
    }

    private data class FetchPurchase(val ref: Ref, val itemsOffset: Int, val itemsLimit: Int, val itemsOrder: PurchaseItemCriteria.OrderBy?) : Op {
        override suspend fun apply(side: Side): String {
            val id = ref.resolve(side.purchaseIds) ?: return "no id"
            val projection = deepPurchase().also {
                it.items = ProjectionList(deepItem(), PurchaseItemCriteria().withOrderBy(itemsOrder), itemsLimit, itemsOffset)
            }
            return side.purchases.fetchById(id, projection)?.let { render(it, side) } ?: "null"
        }
    }

    private enum class PurchaseFilter { USER_ID, PRODUCT_ID, BUY_DATE_BETWEEN, BUY_DATE_LT, PURCHASE_ID_IN }

    private data class SearchPurchases(
        val filter: PurchaseFilter, val refs: List<Ref>, val a: Instant?, val b: Instant?,
        val order: PurchaseCriteria.OrderBy?, val offset: Int, val limit: Int,
    ) : Op {
        fun criteria(side: Side): PurchaseCriteria {
            val c = PurchaseCriteria().withOrderBy(order)
            val first = refs.firstOrNull() ?: Ref(-1)
            when (filter) {
                PurchaseFilter.USER_ID -> c.withUserId(first.resolve(side.userIds))
                PurchaseFilter.PRODUCT_ID -> c.withProductId(first.resolve(side.productIds))
                PurchaseFilter.BUY_DATE_BETWEEN -> c.buyDate.between(a, b)
                PurchaseFilter.BUY_DATE_LT -> c.buyDate.lt(a)
                PurchaseFilter.PURCHASE_ID_IN -> c.purchaseId.isIn(refs.mapNotNull { it.resolve(side.purchaseIds) })
            }
            return c
        }

        override suspend fun apply(side: Side): String {
            val found = side.purchases.fetch(criteria(side).withProjection(deepPurchase()), offset, limit).map { render(it, side) }
            return "count=${side.purchases.count(criteria(side))} $found"
        }
    }

    private enum class ItemFilter { AMOUNT_GT, PRICE_BETWEEN, KEY }

    private data class SearchItems(
        val filter: ItemFilter, val key: ItemKey, val ref: Ref, val amount: Int?, val a: Double?, val b: Double?,
        val order: PurchaseItemCriteria.OrderBy?, val offset: Int, val limit: Int,
    ) : Op {
        fun criteria(side: Side): PurchaseItemCriteria {
            val c = if (filter == ItemFilter.KEY) itemCriteria(key, ref, side) else PurchaseItemCriteria()
            c.withOrderBy(order)
            when (filter) {
                ItemFilter.AMOUNT_GT -> c.amount.gt(amount)
                ItemFilter.PRICE_BETWEEN -> c.price.between(a, b)
                ItemFilter.KEY -> Unit
            }
            return c
        }

        override suspend fun apply(side: Side): String {
            val found = side.items.fetch(criteria(side).withProjection(deepItem()), offset, limit).map { render(it, side) }
            return "count=${side.items.count(criteria(side))} $found"
        }
    }

    // :: Generators

    private val refOrNone: Arb<Ref?> = Gen.refs.orNull(0.1)

    private val dates: Arb<Instant?> = Arb.choose(
        // 1990 to 2060, to the nanosecond
        6 to arbitrary { Instant.fromEpochSeconds(Arb.long(631_152_000L..2_840_140_800L).bind(), Arb.int(0..999_999_999).bind()) },
        2 to Arb.element(
            Instant.parse("1970-01-01T00:00:00Z"),
            Instant.parse("2026-03-08T07:30:00Z"),
            Instant.parse("1900-01-01T00:00:00Z"),
            Instant.parse("0001-01-01T00:00:00Z"),
            Instant.parse("9999-12-31T23:59:59.999999999Z"),
            Instant.parse("2026-06-30T09:59:59.999999999Z"),
            // outside the years a TIMESTAMP column reads back
            Instant.fromEpochSeconds(253_402_300_800L),
            Instant.fromEpochSeconds(-62_135_596_801L),
            Instant.fromEpochSeconds(-99_999_999_999_999L),
        ),
        1 to Arb.constant(null),
    )

    private val amounts: Arb<Int?> = Arb.choose(
        6 to Arb.int(1..20),
        2 to Arb.element(0, -1, Int.MAX_VALUE, Int.MIN_VALUE),
        1 to Arb.constant(null),
    )

    private val masks = Arb.int(0..31)

    private val operation: Arb<Op> = Arb.choose(
        4 to arbitrary { InsertPurchase(refOrNone.bind(), dates.bind()) },
        2 to arbitrary { UpdatePurchase(Gen.refs.bind(), refOrNone.bind(), dates.bind(), Arb.enum<UpdateMode>().bind(), masks.bind()) },
        1 to arbitrary { DeletePurchases(Arb.enum<PurchaseKey>().bind(), Gen.refs.bind()) },
        5 to arbitrary { InsertItem(refOrNone.bind(), refOrNone.bind(), amounts.bind(), Gen.prices.bind()) },
        3 to arbitrary {
            UpdateItem(
                Gen.refs.bind(), refOrNone.bind(), refOrNone.bind(), amounts.bind(), Gen.prices.bind(),
                Arb.enum<UpdateMode>().bind(), masks.bind(),
            )
        },
        1 to arbitrary { DeleteItems(Arb.enum<ItemKey>().bind(), Gen.refs.bind()) },
        2 to arbitrary {
            FetchPurchase(Gen.refs.bind(), Gen.offsets.bind(), Gen.limits.bind(), Gen.orderOrNone<PurchaseItemCriteria.OrderBy>().bind())
        },
        2 to arbitrary {
            SearchPurchases(
                Arb.enum<PurchaseFilter>().bind(), Arb.list(Gen.refs, 0..3).bind(), dates.bind(), dates.bind(),
                Gen.orderOrNone<PurchaseCriteria.OrderBy>().bind(), Gen.offsets.bind(), Gen.limits.bind(),
            )
        },
        2 to arbitrary {
            SearchItems(
                Arb.enum<ItemFilter>().bind(), Arb.enum<ItemKey>().bind(), Gen.refs.bind(), amounts.bind(),
                Gen.prices.bind(), Gen.prices.bind(), Gen.orderOrNone<PurchaseItemCriteria.OrderBy>().bind(),
                Gen.offsets.bind(), Gen.limits.bind(),
            )
        },
    )

    private val operations: Arb<List<Op>> = Arb.list(operation, 1..14)
}

// :: Projections and rendering

private fun deepItem(): PurchaseItem {
    val pv = ProjectionValues
    return PurchaseItem().also {
        it.id = pv.i64
        it.amount = pv.i32
        it.price = pv.f64
        it.purchase = Purchase().also { p -> p.id = pv.i64 }
        it.product = Product().also { p -> p.id = pv.i64; p.name = pv.str }
    }
}

private fun deepPurchase(): Purchase {
    val pv = ProjectionValues
    return Purchase().also {
        it.id = pv.i64
        it.buyDate = pv.instant
        it.user = User().also { u -> u.id = pv.i64; u.name = pv.str }
        it.items = pv.singletonList(deepItem(), PurchaseItemCriteria().withOrderBy(PurchaseItemCriteria.OrderBy.OLDEST_FIRST))
    }
}

/**
 * A purchase inserted without a date is dated by the server when recorded: the two sides record it a few milliseconds
 * apart, so a date of the last minutes reads as "now".
 */
private fun dateOf(date: Instant?): String =
    if (date != null && abs((Clock.System.now() - date).inWholeMinutes) < 5) "now" else date.toString()
