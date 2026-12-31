package br.com.wdc.store.test.service

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.ApiSession
import br.com.wdc.framework.api.server.ImplementationChecks
import br.com.wdc.framework.api.server.LocalActionRunner
import br.com.wdc.framework.api.session.UserSession
import br.com.wdc.framework.jooq.TransactionAwareConnectionProvider
import br.com.wdc.framework.persistence.transaction.TransactionServiceImpl
import br.com.wdc.store.api.impl.StoreApiImpls
import br.com.wdc.store.api.product.ProductPriceUpdate
import br.com.wdc.store.api.purchase.PurchaseCreate
import br.com.wdc.store.api.purchase.PurchaseCreate.Checkout
import br.com.wdc.store.api.purchase.PurchaseCreate.PurchaseLine
import br.com.wdc.store.domain.StoreTransactions
import br.com.wdc.store.domain.security.Role
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * A write refused for who asks is refused before its transaction (ADR 0182): an implementation's constructor checks
 * the roles and the user, and the invoker opens the transaction only once it is made. The Store's transactions count
 * the ones they begin, and its connections the statements; the framework's guard makes every implementation of the
 * Store as the invoker makes it (a public action's with no user; any other's with a user who holds no role and with
 * one who holds every role), and none touches the database.
 */
class NoTransactionForARefusalTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-refusal")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        private fun begun(): Long = (StoreTransactions.BEAN.get() as TransactionServiceImpl).transactionsBegun

        /** The actions in the process for [session]: through their codecs, as over the network. */
        private fun actions(session: UserSession? = null) =
            LocalActionRunner(StoreApiImpls.REGISTRY.get()!!.invoker(), throughCodecs = true, session = { session ?: ApiSession.ANONYMOUS })

        private fun signIn(userName: String): UserSession {
            val session = UserSession { actions() }
            runBlocking { session.signIn(userName, userName) }
            return session
        }

        private fun priceChange() = ProductPriceUpdate(DBReset.FLASH_DRIVE_2GB_ID, 12.34)
    }

    @Test
    fun noImplementation_touchesTheDatabase_whenItIsMade() {
        val transactions = StoreTransactions.BEAN.get() as TransactionServiceImpl
        val connections =
            StoreDSLContext.BEAN.get().configuration().connectionProvider() as TransactionAwareConnectionProvider

        ImplementationChecks.assertMadeWithoutTheDatabase(StoreApiImpls.REGISTRY.get()!!, Role.names(Role.entries.toSet())) {
            transactions.transactionsBegun + connections.connectionsAcquired
        }
    }

    @Test
    fun aWriteForSomeRoles_opensATransaction_forAUserWhoHoldsOne() {
        val admin = signIn("admin")
        val before = begun()

        runBlocking { actions(admin).run(priceChange()) }

        assertEquals(before + 1, begun(), "the price is written in one transaction")
    }

    @Test
    fun aWriteForSomeRoles_opensNone_forAUserWhoHoldsNone() {
        val customer = signIn("jdoe")
        val before = begun()

        val refused = assertThrows(ApiException::class.java) { runBlocking { actions(customer).run(priceChange()) } }

        assertSame(Api.Error.FORBIDDEN, refused.error, refused.code)
        assertEquals(before, begun(), "no transaction for a refusal")
    }

    /**
     * A call with no user of an action that needs one is refused by the invoker, before it makes the implementation
     * (ADR 0182): what a constructor checks of the user is for a context the invoker never makes.
     */
    @Test
    fun aWriteForItsUser_opensNone_withNoUser() {
        val before = begun()

        val refused = assertThrows(ApiException::class.java) {
            runBlocking {
                actions().run(PurchaseCreate(Checkout("checkout-1", listOf(PurchaseLine(DBReset.FLASH_DRIVE_2GB_ID, 1)))))
            }
        }

        assertSame(Api.Error.SESSION_EXPIRED, refused.error, refused.code)
        assertEquals(before, begun(), "no transaction for a refusal")
    }
}
