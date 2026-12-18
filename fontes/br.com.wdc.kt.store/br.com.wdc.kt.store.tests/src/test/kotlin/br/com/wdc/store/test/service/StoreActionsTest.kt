package br.com.wdc.store.test.service

import br.com.wdc.framework.domain.action.ActionException
import br.com.wdc.framework.domain.action.LocalActionRunner
import br.com.wdc.framework.domain.action.run
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.exception.UnauthenticatedException
import br.com.wdc.store.domain.action.Checkout
import br.com.wdc.store.domain.action.CheckoutLine
import br.com.wdc.store.domain.action.PageRequest
import br.com.wdc.store.domain.action.StoreActions
import br.com.wdc.store.domain.purchaseitem.PurchaseItemCriteria
import br.com.wdc.store.persistence.action.StoreActionHandlers
import br.com.wdc.store.presentation.presenter.open.login.calls.CredentialsCheck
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
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * The server's actions, in process, for a caller: through their codecs, as over the network. Each answers for the
 * caller, whoever the request names; each failure it declares comes back as that failure.
 */
class StoreActionsTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-actions")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    private fun actionsOf(userId: Long?) = LocalActionRunner(StoreActionHandlers.invoker, throughCodecs = true) { userId }

    // the id read at each call: the database, and on PostgreSQL its ids, are made again before each test
    private val fulano = LocalActionRunner(StoreActionHandlers.invoker, throughCodecs = true) { DBReset.FULANO_ID }

    @Test
    fun theHandlers_areExactlyTheDeclaredActions() {
        StoreActionHandlers.registry().requireExactly(StoreActions.ALL)
    }

    @Test
    fun credentialsCheck_knowsTheUser_andRefusesAWrongPassword() = runBlocking {
        val subject = CredentialsCheck(userName = "admin", password = "admin").run()
        assertEquals(DBReset.ADMIN_ID, subject!!.id)
        assertEquals("John Smith", subject.nickName, "the sign-in answers the name the user goes by")
        assertNull(CredentialsCheck(userName = "admin", password = "wrong").run())
    }

    @Test
    fun theCatalog_bringsOneProduct_andTheListWithoutDescriptions() = runBlocking {
        val ball = fulano.run(StoreActions.product, DBReset.WILSON_BALL_ID)
        assertEquals("Wilson Ball", ball.name)
        assertFalse(ball.description.isNullOrBlank())
        val missing = assertThrows(ActionException::class.java) {
            runBlocking { fulano.run(StoreActions.product, 987_654L) }
        }
        assertSame(StoreActions.ProductNotFound, missing.error)

        val list = fulano.run(StoreActions.products)
        assertEquals(
            listOf("Italian Design Coffee Maker", "Thread Seal Tape", "USB Flash Drive 2GB", "Wilson Ball"),
            list.map { it.name },
        )
    }

    @Test
    fun prices_leaveOutAProductThatIsGone() = runBlocking {
        val prices = fulano.run(StoreActions.prices, listOf(DBReset.WILSON_BALL_ID, 987_654L))
        assertEquals(listOf(DBReset.WILSON_BALL_ID to 45.30), prices.map { it.productId to it.price })
    }

    @Test
    fun checkout_recordsThePurchaseAtTheProductsPrices_forTheCaller() = runBlocking {
        val purchaseId = fulano.run(
            StoreActions.checkout,
            Checkout("c1", listOf(CheckoutLine(DBReset.WILSON_BALL_ID, 2), CheckoutLine(DBReset.FLASH_DRIVE_2GB_ID, 1))),
        )

        val purchase = env.purchaseRepo.fetchById(purchaseId)!!
        assertEquals(DBReset.FULANO_ID, purchase.userId, "the purchase is the caller's")
        val items = env.purchaseItemRepo.fetch(PurchaseItemCriteria().withPurchaseId(purchaseId)).associate { it.productId to it.price }
        assertEquals(mapOf(DBReset.WILSON_BALL_ID to 45.30, DBReset.FLASH_DRIVE_2GB_ID to 16.0), items)

        val page = fulano.run(StoreActions.purchases, PageRequest(page = 0, pageSize = 10))
        assertEquals(purchaseId, page.items.first().id, "the newest purchase comes first")
        assertEquals(2 * 45.30 + 16.0, page.items.first().total, 1e-9)

        val receipt = fulano.run(StoreActions.receipt, purchaseId)!!
        assertEquals(2 * 45.30 + 16.0, receipt.total, 1e-9)
        assertEquals(listOf("Wilson Ball", "USB Flash Drive 2GB"), receipt.lines.map { it.productName })
        assertNull(
            actionsOf(DBReset.BEOTRANO_ID).run(StoreActions.receipt, purchaseId),
            "someone else's purchase does not exist",
        )
        assertTrue(actionsOf(DBReset.BEOTRANO_ID).run(StoreActions.purchases, PageRequest(0, 10)).items.none { it.id == purchaseId })
    }

    @Test
    fun checkout_ofACartTheServerRefuses_writesNothing() = runBlocking {
        val before = fulano.run(StoreActions.purchases, PageRequest(0, 10)).totalItems
        val ball = listOf(CheckoutLine(DBReset.WILSON_BALL_ID, 1))
        for ((checkout, error) in listOf(
            Checkout("c1", emptyList()) to StoreActions.InvalidCartItem,
            Checkout("c1", listOf(CheckoutLine(DBReset.WILSON_BALL_ID, 0))) to StoreActions.InvalidCartItem,
            Checkout("", ball) to StoreActions.InvalidCartItem,
            Checkout("a".repeat(65), ball) to StoreActions.InvalidCartItem,
            Checkout("not an id", ball) to StoreActions.InvalidCartItem,
            Checkout("c1", ball + CheckoutLine(987_654L, 1)) to StoreActions.ProductNotFound,
        )) {
            val refused = assertThrows(ActionException::class.java) { runBlocking { fulano.run(StoreActions.checkout, checkout) } }
            assertSame(error, refused.error, "$checkout")
        }
        assertEquals(before, fulano.run(StoreActions.purchases, PageRequest(0, 10)).totalItems)
    }

    /** The answer of a checkout was lost, and the client sends it again: the purchase it made, and nothing bought twice. */
    @Test
    fun theSameCheckoutAgain_answersThePurchaseItMade() = runBlocking {
        val before = fulano.run(StoreActions.purchases, PageRequest(0, 10)).totalItems
        val checkout = Checkout("lost-answer", listOf(CheckoutLine(DBReset.WILSON_BALL_ID, 1)))
        val first = fulano.run(StoreActions.checkout, checkout)
        assertEquals(first, fulano.run(StoreActions.checkout, checkout))
        // the id names the attempt, not its lines: the lines of a repeat are not read again
        assertEquals(first, fulano.run(StoreActions.checkout, checkout.copy(lines = listOf(CheckoutLine(DBReset.FLASH_DRIVE_2GB_ID, 3)))))
        assertEquals(before + 1, fulano.run(StoreActions.purchases, PageRequest(0, 10)).totalItems)

        assertNotEquals(first, fulano.run(StoreActions.checkout, checkout.copy(checkoutId = "another")), "another id, another purchase")
        val beotranos = actionsOf(DBReset.BEOTRANO_ID).run(StoreActions.checkout, checkout)
        assertNotEquals(first, beotranos, "the id is the caller's: the same one from someone else is their own purchase")
        assertNull(fulano.run(StoreActions.receipt, beotranos))
    }

    /**
     * The same checkout twice at once (a retry while the first is still being recorded): the second waits for the
     * first and answers its purchase, instead of failing on the unique id or buying again.
     */
    @Test
    fun theSameCheckoutTwiceAtOnce_isOnePurchase() = runBlocking {
        val before = fulano.run(StoreActions.purchases, PageRequest(0, 10)).totalItems
        repeat(10) { round ->
            val checkout = Checkout("at-once-$round", listOf(CheckoutLine(DBReset.WILSON_BALL_ID, 1)))
            val answers = (1..2).map { async(Dispatchers.IO) { fulano.run(StoreActions.checkout, checkout) } }.awaitAll()
            assertEquals(1, answers.toSet().size, "round $round: $answers")
        }
        assertEquals(before + 10, fulano.run(StoreActions.purchases, PageRequest(0, 10)).totalItems)
    }

    @Test
    fun aPageOutsideTheCap_isTheRequestsFault() {
        for (request in listOf(PageRequest(-1, 10), PageRequest(0, 0), PageRequest(0, 1001))) {
            assertThrows(InvalidRequestException::class.java) { runBlocking { fulano.run(StoreActions.purchases, request) } }
        }
    }

    @Test
    fun withoutACaller_everyActionIsRefused() {
        val nobody = actionsOf(null)
        assertThrows(UnauthenticatedException::class.java) { runBlocking { nobody.run(StoreActions.products) } }
        assertThrows(UnauthenticatedException::class.java) {
            runBlocking { nobody.run(StoreActions.checkout, Checkout("c1", listOf(CheckoutLine(DBReset.WILSON_BALL_ID, 1)))) }
        }
    }
}
