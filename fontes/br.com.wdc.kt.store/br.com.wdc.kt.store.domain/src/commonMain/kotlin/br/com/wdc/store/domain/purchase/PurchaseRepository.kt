package br.com.wdc.store.domain.purchase

import br.com.wdc.framework.commons.util.AtomicRef
import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.framework.domain.repository.Repository
import br.com.wdc.framework.domain.repository.RowCap
import br.com.wdc.store.domain.user.User

interface PurchaseRepository : Repository<Purchase, PurchaseCriteria, Long> {

    /** The purchase and the user id; items come only when asked for. */
    override fun ownFieldsProjection(): Purchase {
        val pv = ProjectionValues
        return Purchase().apply {
            id = pv.i64
            buyDate = pv.instant
            user = User().apply { id = pv.i64 }
        }
    }

    override suspend fun fetchById(id: Long, projection: Purchase?): Purchase? =
        fetch(PurchaseCriteria().withPurchaseId(id).withProjection(projection ?: ownFieldsProjection()), 0, 1).firstOrNull()

    /** The purchase the user's checkout [checkoutId] made, or `null` when no purchase of the user has that id. */
    suspend fun idOfCheckout(userId: Long, checkoutId: String): Long?

    /**
     * Records [purchase], with its items, as the one its user's checkout [checkoutId] made (the id is unique per user).
     * When that checkout made a purchase meanwhile — the same checkout sent again, recorded by another transaction while
     * this one ran — it records nothing and answers that purchase.
     *
     * @return the id of the checkout's purchase: the one recorded here, or the one that was there
     */
    suspend fun insertForCheckout(purchase: Purchase, checkoutId: String): Long

    companion object {
        val BEAN = AtomicRef<PurchaseRepository>()

        /**
         * The most items of a purchase one projection asks for. Nothing bounds how many items a purchase has, so its
         * items are asked as a slice — a `ProjectionList` with a limit of at most this, paged with its offset — and a
         * projection that asks for them without a limit is refused.
         */
        const val MAX_ITEMS: Int = RowCap.MAX_ROWS
    }
}
