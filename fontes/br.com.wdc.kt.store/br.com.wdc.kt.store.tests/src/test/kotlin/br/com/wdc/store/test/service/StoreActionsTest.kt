package br.com.wdc.store.test.service

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiError
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.server.LocalActionRunner
import br.com.wdc.store.api.StoreApi
import br.com.wdc.store.api.impl.StoreApiImpls
import br.com.wdc.store.api.impl.StoreCaller
import br.com.wdc.store.api.product.ProductListQuery
import br.com.wdc.store.api.product.ProductPricesQuery
import br.com.wdc.store.api.product.ProductQuery
import br.com.wdc.store.api.product.ProductStructs
import br.com.wdc.store.api.purchase.PurchaseCreate
import br.com.wdc.store.api.purchase.PurchaseCreate.Checkout
import br.com.wdc.store.api.purchase.PurchaseCreate.PurchaseLine
import br.com.wdc.store.api.purchase.PurchaseStructs
import br.com.wdc.store.api.purchase.PurchasesPageQuery
import br.com.wdc.store.api.purchase.ReceiptQuery
import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria
import br.com.wdc.framework.api.session.SessionStructs
import br.com.wdc.framework.api.session.UserSession
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * The Store's actions, in process, for a caller: through their codecs, as over the network. Each answers for the
 * caller, whoever the request names; each error it declares comes back as that error.
 */
class StoreActionsTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-actions")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    private fun actionsOf(userId: Long?) = LocalActionRunner(StoreApiImpls.invoker, throughCodecs = true) { userId?.let { StoreCaller(it, setOf("CUSTOMER")) } }

    // the id read at each call: the database, and on PostgreSQL its ids, are made again before each test
    private val jdoe = LocalActionRunner(StoreApiImpls.invoker, throughCodecs = true) { StoreCaller(DBReset.JOHN_DOE_ID, setOf("CUSTOMER")) }

    private fun purchasesOf(runner: LocalActionRunner<StoreCaller>) =
        runBlocking { runner.run(PurchasesPageQuery(page = 1, pageSize = 10)).page }

    /** The error [action] answers; fails if it answers anything else. */
    private fun errorOf(runner: LocalActionRunner<StoreCaller>, action: ApiAction<*>): ApiError =
        assertThrows(ApiException::class.java) { runBlocking { runner.run(action) } }.error

    @Test
    fun theImplementations_areExactlyTheDeclaredActions() {
        StoreApiImpls.registry().requireExactly(StoreApi.ALL)
    }

    @Test
    fun theSignIn_knowsTheUser_andRefusesAWrongPassword() = runBlocking {
        val session = UserSession { LocalActionRunner(StoreApiImpls.invoker, throughCodecs = true) { null } }
        val user = session.signIn(userName = "admin", password = "admin").user
        assertEquals(DBReset.ADMIN_ID, user.id)
        assertEquals("John Smith", user.name, "the sign-in answers the name the user goes by")
        assertEquals(listOf("ADMIN"), user.roles)
        val wrong = assertThrows(ApiException::class.java) { runBlocking { session.signIn(userName = "admin", password = "wrong") } }
        assertEquals(SessionStructs.Error.INVALID_CREDENTIALS, wrong.error)
    }

    @Test
    fun theCatalog_bringsOneProduct_andTheListWithoutDescriptions() = runBlocking {
        val ball = jdoe.run(ProductQuery(DBReset.WILSON_BALL_ID)).product
        assertEquals("Wilson Ball", ball.name)
        assertFalse(ball.description.isNullOrBlank())
        assertSame(ProductStructs.Error.NOT_FOUND, errorOf(jdoe, ProductQuery(987_654L)))

        val list = jdoe.run(ProductListQuery()).products
        assertEquals(
            listOf("2GB Flash Drive", "Italian Design Coffee Maker", "Thread Seal Tape", "Wilson Ball"),
            list.map { it.name },
        )
        assertTrue(list.all { it.description == null }, "a list brings no description")
        assertEquals(2, jdoe.run(ProductListQuery(limit = 2)).products.size)
    }

    @Test
    fun prices_leaveOutAProductThatIsGone() = runBlocking {
        val prices = jdoe.run(ProductPricesQuery(listOf(DBReset.WILSON_BALL_ID, 987_654L))).prices
        assertEquals(listOf(DBReset.WILSON_BALL_ID to 45.30), prices.map { it.productId to it.price })
    }

    @Test
    fun checkout_recordsThePurchaseAtTheProductsPrices_forTheCaller() = runBlocking {
        val lines = listOf(PurchaseLine(DBReset.WILSON_BALL_ID, 2), PurchaseLine(DBReset.FLASH_DRIVE_2GB_ID, 1))
        val purchaseId = jdoe.run(PurchaseCreate(Checkout("c1", lines))).purchaseId

        val purchase = env.purchaseRepo.fetchById(purchaseId)!!
        assertEquals(DBReset.JOHN_DOE_ID, purchase.userId, "the purchase is the caller's")
        val items = env.purchaseItemRepo.fetch(PurchaseItemCriteria().withPurchaseId(purchaseId)).associate { it.productId to it.price }
        assertEquals(mapOf(DBReset.WILSON_BALL_ID to 45.30, DBReset.FLASH_DRIVE_2GB_ID to 16.0), items)

        val page = purchasesOf(jdoe)
        assertEquals(purchaseId, page.items.first().id, "the newest purchase comes first")
        assertEquals(2 * 45.30 + 16.0, page.items.first().total, 1e-9)

        val receipt = jdoe.run(ReceiptQuery(purchaseId)).receipt
        assertEquals(2 * 45.30 + 16.0, receipt.total, 1e-9)
        assertEquals(listOf("Wilson Ball", "2GB Flash Drive"), receipt.lines.map { it.productName })
        val jroe = actionsOf(DBReset.JANE_ROE_ID)
        assertSame(PurchaseStructs.Error.NOT_FOUND, errorOf(jroe, ReceiptQuery(purchaseId)), "someone else's purchase does not exist")
        assertTrue(purchasesOf(jroe).items.none { it.id == purchaseId })
    }

    @Test
    fun checkout_ofACartTheServerRefuses_writesNothing() {
        val before = purchasesOf(jdoe).totalItems
        val ball = listOf(PurchaseLine(DBReset.WILSON_BALL_ID, 1))
        for ((checkout, error) in listOf(
            Checkout("c1", emptyList()) to PurchaseStructs.Error.INVALID_ITEM,
            Checkout("c1", listOf(PurchaseLine(DBReset.WILSON_BALL_ID, 0))) to PurchaseStructs.Error.INVALID_ITEM,
            Checkout("", ball) to Api.Error.INVALID_INPUT,
            Checkout("a".repeat(65), ball) to Api.Error.INVALID_INPUT,
            Checkout("not an id", ball) to Api.Error.INVALID_INPUT,
            Checkout("c1", ball + PurchaseLine(987_654L, 1)) to PurchaseStructs.Error.PRODUCT_NOT_FOUND,
        )) {
            assertSame(error, errorOf(jdoe, PurchaseCreate(checkout)), "$checkout")
        }
        assertEquals(before, purchasesOf(jdoe).totalItems)
    }

    /** The answer of a checkout was lost, and the client sends it again: the purchase it made, and nothing bought twice. */
    @Test
    fun theSameCheckoutAgain_answersThePurchaseItMade() = runBlocking {
        val before = purchasesOf(jdoe).totalItems
        val checkout = Checkout("lost-answer", listOf(PurchaseLine(DBReset.WILSON_BALL_ID, 1)))
        suspend fun buy(runner: LocalActionRunner<StoreCaller>, it: Checkout) = runner.run(PurchaseCreate(it)).purchaseId
        val first = buy(jdoe, checkout)
        assertEquals(first, buy(jdoe, checkout))
        // the id names the attempt, not its lines: the lines of a repeat are not read again
        assertEquals(first, buy(jdoe, checkout.copy(lines = listOf(PurchaseLine(DBReset.FLASH_DRIVE_2GB_ID, 3)))))
        assertEquals(before + 1, purchasesOf(jdoe).totalItems)

        assertNotEquals(first, buy(jdoe, checkout.copy(checkoutId = "another")), "another id, another purchase")
        val jroes = buy(actionsOf(DBReset.JANE_ROE_ID), checkout)
        assertNotEquals(first, jroes, "the id is the caller's: the same one from someone else is their own purchase")
        assertSame(PurchaseStructs.Error.NOT_FOUND, errorOf(jdoe, ReceiptQuery(jroes)))
    }

    /**
     * The same checkout twice at once (a retry while the first is still being recorded): the second waits for the
     * first and answers its purchase, instead of failing on the unique id or buying again.
     */
    @Test
    fun theSameCheckoutTwiceAtOnce_isOnePurchase() = runBlocking {
        val before = purchasesOf(jdoe).totalItems
        repeat(10) { round ->
            val checkout = PurchaseCreate(Checkout("at-once-$round", listOf(PurchaseLine(DBReset.WILSON_BALL_ID, 1))))
            val answers = (1..2).map { async(Dispatchers.IO) { jdoe.run(checkout).purchaseId } }.awaitAll()
            assertEquals(1, answers.toSet().size, "round $round: $answers")
        }
        assertEquals(before + 10, purchasesOf(jdoe).totalItems)
    }

    @Test
    fun aPageOutsideTheCap_isTheRequestsFault() {
        for (request in listOf(PurchasesPageQuery(0, 10), PurchasesPageQuery(1, 0), PurchasesPageQuery(1, 1001))) {
            assertSame(Api.Error.INVALID_INPUT, errorOf(jdoe, request), "$request")
        }
    }

    @Test
    fun withoutACaller_everyActionIsRefused() {
        val nobody = actionsOf(null)
        assertSame(Api.Error.SESSION_EXPIRED, errorOf(nobody, ProductListQuery()))
        assertSame(
            Api.Error.SESSION_EXPIRED,
            errorOf(nobody, PurchaseCreate(Checkout("c1", listOf(PurchaseLine(DBReset.WILSON_BALL_ID, 1))))),
        )
    }
}
