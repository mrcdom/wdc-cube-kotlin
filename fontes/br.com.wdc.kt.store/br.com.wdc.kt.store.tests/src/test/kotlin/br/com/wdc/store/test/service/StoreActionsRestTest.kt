package br.com.wdc.store.test.service

import br.com.wdc.framework.domain.action.ActionException
import br.com.wdc.framework.domain.action.run
import br.com.wdc.framework.domain.exception.UnauthenticatedException
import br.com.wdc.store.domain.action.Checkout
import br.com.wdc.store.domain.action.CheckoutLine
import br.com.wdc.store.domain.action.StoreActions
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TEST_JWT_SECRET
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * The server's actions over HTTP (`/api/action`), as a client runs them: the caller is the user the token names, a
 * failure the action declares arrives as that failure, and without a token nothing is answered.
 */
class StoreActionsRestTest {

    companion object {
        private val env = RestTestEnvironment("wedocode-store-rest-actions", jwtSecret = TEST_JWT_SECRET)

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    @Test
    fun theShoppingWorkflow_overHttp() = runBlocking {
        StoreServiceTestAlgorithm.testFullShoppingWorkflow(admin = env.actionsAs("admin"), other = env.actionsAs("fulano"))
    }

    @Test
    fun aDeclaredFailure_arrivesAsItself() {
        val fulano = env.actionsAs("fulano")
        val missing = assertThrows(ActionException::class.java) { runBlocking { fulano.run(StoreActions.product, 987_654L) } }
        assertEquals(StoreActions.ProductNotFound, missing.error)
        val refused = assertThrows(ActionException::class.java) {
            runBlocking { fulano.run(StoreActions.checkout, Checkout("c1", listOf(CheckoutLine(DBReset.WILSON_BALL_ID, 0)))) }
        }
        assertEquals(StoreActions.InvalidCartItem, refused.error)
    }

    /** The answer of a checkout is lost and the client sends it again: over HTTP too, one purchase. */
    @Test
    fun theSameCheckoutTwice_isOnePurchase() = runBlocking {
        val fulano = env.actionsAs("fulano")
        val checkout = Checkout("lost-answer", listOf(CheckoutLine(DBReset.WILSON_BALL_ID, 1)))
        val first = fulano.run(StoreActions.checkout, checkout)
        assertEquals(first, fulano.run(StoreActions.checkout, checkout))
    }

    @Test
    fun withoutAToken_nothingIsAnswered() {
        val anonymous = env.anonymousActions()
        for (call in listOf<suspend () -> Any?>(
            { anonymous.run(StoreActions.products) },
            { anonymous.run(StoreActions.checkout, Checkout("c1", listOf(CheckoutLine(DBReset.WILSON_BALL_ID, 1)))) },
        )) {
            assertThrows(UnauthenticatedException::class.java) { runBlocking { call() } }
        }
    }
}
