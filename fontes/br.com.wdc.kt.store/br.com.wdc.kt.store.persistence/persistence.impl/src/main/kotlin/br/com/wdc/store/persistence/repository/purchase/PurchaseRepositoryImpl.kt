package br.com.wdc.store.persistence.repository.purchase

import br.com.wdc.framework.domain.pagination.Counted
import br.com.wdc.framework.domain.repository.RowCap
import br.com.wdc.framework.domain.exception.ConstraintViolationException
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.jooq.ChangedColumns
import br.com.wdc.framework.jooq.CriterionTranslator
import br.com.wdc.framework.jooq.DataGuard
import br.com.wdc.framework.jooq.JsonChildQueryBuilder
import br.com.wdc.framework.jooq.JsonQuery
import br.com.wdc.framework.jooq.JsonQueryBuilder
import br.com.wdc.framework.jooq.NewColumns
import br.com.wdc.store.domain.model.PlatformDateTime
import br.com.wdc.store.domain.purchase.Purchase
import br.com.wdc.store.domain.purchase.PurchaseCriteria
import br.com.wdc.store.domain.purchase.PurchaseCriteria.OrderBy
import br.com.wdc.store.domain.purchase.PurchaseRepository
import br.com.wdc.store.persistence.repository.BaseRepositoryImpl
import br.com.wdc.store.persistence.repository.purchaseitem.PurchaseItemRepositoryImpl
import br.com.wdc.store.persistence.repository.user.UserRepositoryImpl
import br.com.wdc.store.persistence.scheme.sequences.SQ_PURCHASE
import br.com.wdc.store.persistence.scheme.tables.EnPurchase
import br.com.wdc.store.persistence.scheme.tables.references.EN_PURCHASE
import br.com.wdc.store.persistence.scheme.tables.references.EN_PURCHASEITEM
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.jooq.Condition
import org.jooq.SortField
import org.jooq.impl.DSL
import org.jooq.SQLDialect
import kotlin.time.Clock

class PurchaseRepositoryImpl : BaseRepositoryImpl(), PurchaseRepository {

    /**
     * Inserts the purchase and, if it went in, the items it carries (each with the item's default projection). A
     * purchase without a date is dated now, when it is recorded.
     */
    override suspend fun insert(bean: Purchase, projection: Purchase?): Boolean = insertUnder(bean, projection, null)

    override suspend fun idOfCheckout(userId: Long, checkoutId: String): Long? =
        dsl().select(EN_PURCHASE.ID).from(EN_PURCHASE)
            .where(EN_PURCHASE.USERID.eq(userId).and(EN_PURCHASE.CHECKOUT_ID.eq(checkoutId)))
            .fetchOne()?.value1()

    /**
     * Inserts the purchase under its checkout only when no purchase of the user has it (`ON CONFLICT DO NOTHING` on the
     * unique user and checkout): a copy recorded by a transaction still running makes this one wait for it, and then
     * record nothing. No row of the user is locked: two checkouts of one user that are not copies run side by side.
     */
    override suspend fun insertForCheckout(purchase: Purchase, checkoutId: String): Long {
        val userId = purchase.user?.id ?: throw InvalidRequestException("a purchase for a checkout without its user")
        if (insertUnder(purchase, null, checkoutId)) return checkNotNull(purchase.id)
        return idOfCheckout(userId, checkoutId) ?: error("The checkout $checkoutId conflicted, and no purchase of the user has it")
    }

    /**
     * Inserts the purchase and its items; with a [checkoutId], under it, and only when no purchase of the user has it:
     * a conflict on the checkout records nothing. The date is the purchase's own, or now; it is written whatever the
     * projection says, since a purchase is dated when it is recorded, and the bean carries it as the column keeps it
     * (to the microsecond), as a read of the row would give it.
     *
     * @return whether the purchase was recorded
     */
    private fun insertUnder(purchase: Purchase, projection: Purchase?, checkoutId: String?): Boolean {
        val dsl = dsl()
        val id = purchase.id ?: dsl.nextval(SQ_PURCHASE).also { purchase.id = it }
        val buyDate = toColumn(purchase.buyDate ?: Clock.System.now())
        purchase.buyDate = fromColumn(buyDate)

        val columns = NewColumns(dsl, EN_PURCHASE, purchase, projection)
            .put(EN_PURCHASE.ID, id)
            .set(EN_PURCHASE.USERID, Purchase::userId)
            .put(EN_PURCHASE.BUYDATE, buyDate)
            .put(EN_PURCHASE.CHECKOUT_ID, checkoutId)
        val inserted = if (checkoutId == null) {
            columns.execute() > 0
        } else {
            try {
                columns.insert().onConflict(EN_PURCHASE.USERID, EN_PURCHASE.CHECKOUT_ID).doNothing().execute() > 0
            } catch (caught: ConstraintViolationException) {
                // H2 runs the clause as a MERGE, which fails on a copy committed while it waited instead of doing
                // nothing; there a failed statement leaves the transaction going, and the copy is read next
                if (dsl.dialect().family() != SQLDialect.H2) throw caught
                false
            }
        }
        if (inserted) {
            purchase.items?.forEach { item ->
                item.purchase = purchase
                PurchaseItemRepositoryImpl.insertRow(item, null)
            }
        }
        return inserted
    }

    /** Updates the purchase; the items are not touched — they have their own repository. */
    override suspend fun update(newBean: Purchase, oldBean: Purchase?, projection: Purchase?): Boolean {
        val id = newBean.id ?: throw InvalidRequestException("update of Purchase without the key (id)")
        val prj = projection ?: ownFieldsProjection()
        // no projection nor oldBean: compares with the empty entity, and only fields with a value go into the UPDATE
        val base = oldBean ?: if (projection == null) Purchase() else null

        val columns = ChangedColumns(dsl(), EN_PURCHASE, newBean, base, prj)
        columns.set(EN_PURCHASE.USERID, Purchase::userId)
        columns.set(EN_PURCHASE.BUYDATE, Purchase::buyDate) { it?.let(::toColumn) }
        return columns.execute(EN_PURCHASE.ID.eq(id))
    }

    /** Removes the purchases matching the criteria and, before them, their items. */
    override suspend fun delete(criteria: PurchaseCriteria): Int {
        requireFilter(criteria, "Purchase")
        val dsl = dsl()
        // The keys are resolved first: the criteria may depend on the items (productId), which go first.
        val ids = dsl.select(EN_PURCHASE.ID).from(EN_PURCHASE).where(conditions(EN_PURCHASE, criteria, "xpi0"))
            .fetch(EN_PURCHASE.ID)
        if (ids.isEmpty()) {
            return 0
        }
        // in parts: a statement holds a bounded number of parameters (PostgreSQL's driver, 32767)
        var deleted = 0
        for (part in ids.chunked(DELETE_PART)) {
            dsl.deleteFrom(EN_PURCHASEITEM).where(EN_PURCHASEITEM.PURCHASEID.`in`(part)).execute()
            deleted += dsl.deleteFrom(EN_PURCHASE).where(EN_PURCHASE.ID.`in`(part)).execute()
        }
        return deleted
    }

    override suspend fun count(criteria: PurchaseCriteria): Int =
        dsl().selectCount().from(EN_PURCHASE).where(conditions(EN_PURCHASE, criteria, "xpi0")).fetchOne()!!.value1()

    override suspend fun fetch(criteria: PurchaseCriteria, offset: Int, limit: Int): List<Purchase> {
        val queryLimit = RowCap.queryLimit(offset, limit)
        return RowCap.fetched(
            requestedLimit = limit,
            rows = QUERY.fetchToList(projectionFrom(criteria)) { t, q ->
                val step = q.where(conditions(t, criteria, "xpi0"))
                step.orderBy(orderingOf(t, criteria))
                step.limit(queryLimit)
                if (offset > 0) step.offset(offset)
            },
        )
    }

    /**
     * The slice and its total in one statement: the page of purchases a screen shows, and the count its pager reads
     * (`fetchPage` is made of it).
     */
    override suspend fun fetchAndCount(criteria: PurchaseCriteria, offset: Int, limit: Int): Counted<Purchase> {
        val queryLimit = RowCap.queryLimit(offset, limit)
        val counted = QUERY.fetchAndCount(
            prjBean = projectionFrom(criteria),
            where = { t, ctx -> conditions(t, criteria, ctx.alias("xpi")) },
            order = { t, _ -> orderingOf(t, criteria) },
            offset = offset,
            limit = queryLimit,
        )
        RowCap.fetched(requestedLimit = limit, rows = counted.items)
        return counted
    }

    /** The criteria's projection, with the id ensured; without one, the default. */
    private fun projectionFrom(criteria: PurchaseCriteria): Purchase {
        val projection = criteria.projection ?: return ownFieldsProjection()
        if (projection.id == null) {
            projection.id = 0L
        }
        return projection
    }

    companion object {
        /** How many purchases one delete names. */
        internal const val DELETE_PART = 1000

        /**
         * What a query that starts from the purchases must not be asked for.
         *
         * The items of a purchase without a limit: nothing bounds how many items a purchase has, so they are asked as a
         * slice of at most [PurchaseRepository.MAX_ITEMS], paged with its offset.
         *
         * The items of a purchase do not bring the purchase's items again: an item's `purchase` is the way back of
         * the purchase's `items`, so each of the N items would carry all N — and the way round could be followed again
         * from there, any number of times. Refusing the first turn leaves none. (The repository of items says the same
         * of the queries that start from it.)
         */
        private fun checkProjection(projection: Purchase) {
            RowCap.requireLimit(projection.items, "items", PurchaseRepository.MAX_ITEMS)
            if (projection.items?.any { !it.purchase?.items.isNullOrEmpty() } == true) {
                throw InvalidRequestException("The items of a purchase do not bring its items again")
            }
        }

        val QUERY: JsonQuery<Purchase, EnPurchase> = JsonQueryBuilder<Purchase, EnPurchase>()
            .setAlias("p")
            .setBeanFactory(::Purchase)
            .setTableFactory { alias -> EN_PURCHASE.`as`(alias) }
            .setDSLContextSupplier(BaseRepositoryImpl::dsl)
            .setOrdering(::orderingOf)
            .setProjectionCheck(::checkProjection)
            .addI64("id", { it.id }, { b, v -> b.id = v }, { it.ID })
            .addIlt("buyDate", { it.buyDate }, { b, v -> b.buyDate = v }, { it.BUYDATE })
            // the relations are declared on demand: purchase and item reference each other
            .lazy { qb ->
                qb.addBeanField(
                    "user", { it.user }, { b, v -> b.user = v }, UserRepositoryImpl.QUERY,
                    { cq ->
                        cq.where()
                            .and(cq.childTable.ID.eq(cq.superTable.USERID))
                            .and(UserRepositoryImpl.applyConditions(cq))
                    },
                    { key -> key.addI64("id") { it.USERID } },
                )
                qb.addBeanListField(
                    "items", { it.items }, { b, v -> b.items = v }, PurchaseItemRepositoryImpl.QUERY,
                ) { cq ->
                    cq.where()
                        .and(cq.childTable.PURCHASEID.eq(cq.superTable.ID))
                        .and(PurchaseItemRepositoryImpl.applyConditions(cq))
                }
            }
            .build()

        /**
         * Every ordering by a non-unique field breaks ties by the key. Without one, the key: rows in no order come in
         * whatever order the database finds them, and a slice of that (`offset`, `limit`) is no page of anything.
         */
        fun orderingOf(t: EnPurchase, criteria: Any?): List<SortField<*>> {
            val c = criteria as? PurchaseCriteria ?: return listOf(t.ID.asc())
            return when (c.orderBy ?: return listOf(t.ID.asc())) {
                OrderBy.OLDEST_FIRST -> listOf(t.ID.asc())
                OrderBy.NEWEST_FIRST -> listOf(t.ID.desc())
                OrderBy.MOST_RECENT_PURCHASE_FIRST -> listOf(t.BUYDATE.desc(), t.ID.desc())
                OrderBy.EARLIEST_PURCHASE_FIRST -> listOf(t.BUYDATE.asc(), t.ID.asc())
            }
        }

        /** Condition of the purchase criteria in a relation (the criteria comes from the projection collection). */
        fun applyConditions(cq: JsonChildQueryBuilder<*, EnPurchase>): Condition =
            cq.criteriaAs<PurchaseCriteria>()?.let { conditions(cq.childTable, it, cq.uniqueName("xpi")) } ?: DSL.noCondition()

        /** The column is TIMESTAMP without time zone; the convention is to store the instant in UTC. */
        private fun toColumn(instant: PlatformDateTime): LocalDateTime = DataGuard.timestamp(instant)

        private fun fromColumn(value: LocalDateTime): PlatformDateTime =
            PlatformDateTime.fromEpochSeconds(value.toEpochSecond(ZoneOffset.UTC), value.nano)

        private fun conditions(t: EnPurchase, criteria: PurchaseCriteria, itemAlias: String): Condition = CriterionTranslator.and(
            listOf(
                CriterionTranslator.translate(t.ID, criteria.purchaseId),
                CriterionTranslator.translate(t.USERID, criteria.userId),
                CriterionTranslator.translate(t.BUYDATE, criteria.buyDate, ::toColumn),
                existsItemMatching(t, criteria, itemAlias),
                CriterionTranslator.anyOf(criteria.anyOf) { conditions(t, it, itemAlias) },
            )
        )

        /**
         * Purchases containing the requested product. The product is not a purchase column — it is in the items;
         * the criteria is still a field like the others, and only where the condition applies changes.
         */
        private fun existsItemMatching(t: EnPurchase, criteria: PurchaseCriteria, itemAlias: String): Condition? {
            if (!criteria.hasProductId()) {
                return null
            }
            val item = EN_PURCHASEITEM.`as`(itemAlias)
            val onProduct = CriterionTranslator.translate(item.PRODUCTID, criteria.productId) ?: return null
            return DSL.exists(DSL.selectOne().from(item).where(item.PURCHASEID.eq(t.ID)).and(onProduct))
        }
    }
}
