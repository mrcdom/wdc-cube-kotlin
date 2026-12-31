package br.com.wdc.store.test.service

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.server.ImplementationChecks
import br.com.wdc.framework.api.server.LocalActionRunner
import br.com.wdc.framework.jooq.TransactionAwareConnectionProvider
import br.com.wdc.framework.persistence.transaction.TransactionServiceImpl
import br.com.wdc.store.api.product.ProductPriceUpdate
import br.com.wdc.store.api.purchase.PurchaseCreate
import br.com.wdc.store.api.purchase.PurchaseCreate.Checkout
import br.com.wdc.store.api.purchase.PurchaseCreate.PurchaseLine
import br.com.wdc.store.api.impl.StoreApiImpls
import br.com.wdc.store.domain.StoreTransactions
import br.com.wdc.store.domain.security.Role
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.TestCallers
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * Who may is decided before the transaction: an implementation refuses in its constructor, which the invoker runs
 * before it opens the call's transaction, so a refused write opens none; and no constructor reaches the database, made
 * with the contexts the invoker makes.
 */
class NoTransactionForARefusalTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-refusal")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    private val transactions get() = StoreTransactions.BEAN.get() as TransactionServiceImpl
    private val connections
        get() = StoreDSLContext.BEAN.get().configuration().connectionProvider() as TransactionAwareConnectionProvider

    private val admin = TestCallers.runnerOf(setOf("ADMIN")) { DBReset.ADMIN_ID }
    private val customer = TestCallers.runnerOf(setOf("CUSTOMER")) { DBReset.JOHN_DOE_ID }
    private val nobody = LocalActionRunner(TestCallers.invoker, throughCodecs = true)

    /** How many transactions [runner] opened running [action], which it refuses with [refusal] when one is given. */
    private fun transactionsOf(runner: LocalActionRunner, action: ApiAction<*>, refusal: Any? = null): Long {
        val before = transactions.transactionsBegun
        if (refusal == null) {
            runBlocking { runner.run(action) }
        } else {
            val refused = assertThrows(ApiException::class.java) { runBlocking { runner.run(action) } }
            assertSame(refusal, refused.error)
        }
        return transactions.transactionsBegun - before
    }

    @Test
    fun aPriceChangeByACustomer_opensNoTransaction() {
        val change = ProductPriceUpdate(DBReset.WILSON_BALL_ID, 1.0)
        assertEquals(0L, transactionsOf(customer, change, Api.Error.FORBIDDEN))
        assertEquals(1L, transactionsOf(admin, change), "the same change by an admin opens one")
    }

    /** The invoker's own guard: an action that is not public, called with no user, is refused before it is made. */
    @Test
    fun aPurchaseWithNoUser_opensNoTransaction() {
        val checkout = PurchaseCreate(Checkout("refused", listOf(PurchaseLine(DBReset.WILSON_BALL_ID, 1))))
        assertEquals(0L, transactionsOf(nobody, checkout, Api.Error.SESSION_EXPIRED))
    }

    @Test
    fun everyImplementation_isMadeWithoutTheDatabase() {
        ImplementationChecks.assertMadeWithoutTheDatabase(StoreApiImpls.registry(), Role.names(Role.entries.toSet())) {
            transactions.transactionsBegun + connections.connectionsAcquired
        }
    }
}
