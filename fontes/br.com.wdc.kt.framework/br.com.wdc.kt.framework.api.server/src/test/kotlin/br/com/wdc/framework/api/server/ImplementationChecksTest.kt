package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.sample.CatalogQuery
import br.com.wdc.framework.api.sample.LogoQuery
import br.com.wdc.framework.api.sample.OrderForget
import br.com.wdc.framework.api.sample.OrderQuery
import br.com.wdc.framework.api.sample.PlaceOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Every implementation of a registry is made with the contexts the invoker makes, and reads nothing. */
class ImplementationChecksTest {

    /** What a test's "database" counts: each time a constructor reaches it. */
    private var databaseUses = 0L

    private fun registry() = ApiRegistry(Customers).apply {
        // public: made with no user, and reads nothing
        register(CatalogQuery, { Answering(listOf("ball")) })
        // public: reads the database as it is made
        register(LogoQuery, { databaseUses++; Answering(ByteArray(0)) })
        // reads the database as it is made, whoever asks
        register(OrderQuery, { databaseUses++; Failing(IllegalStateException("not run")) })
        // refuses who holds no role; with every role, it goes on and reads
        register(PlaceOrder, { context -> context.requireRole(setOf("ADMIN")); databaseUses++; Answering(7L) })
        // fails otherwise than by refusing, with an Error as well
        register(OrderForget, { TODO("no store given") })
        requireExactly(listOf(CatalogQuery, LogoQuery, OrderQuery, PlaceOrder, OrderForget))
    }

    private val read = "touched the database: a constructor reads only its context, and the reads are run's"

    @Test
    fun aConstructorThatReads_orFailsOtherwiseThanByRefusing_isNamed_withTheContextsTheInvokerMakes() {
        val problems = ImplementationChecks.madeWithTheDatabase(registry(), setOf("ADMIN", "CUSTOMER")) { databaseUses }
        val todo = "kotlin.NotImplementedError: An operation is not implemented: no store given"
        assertEquals(
            listOf(
                "LogoQuery, made with no user, $read",
                "OrderQuery, made with a user with no roles, $read",
                "OrderQuery, made with a user with every role, $read",
                "PlaceOrder, made with a user with every role, $read",
                "OrderForget, made with a user with no roles, failed: $todo",
                "OrderForget, made with a user with every role, failed: $todo",
            ),
            problems,
        )
    }

    @Test
    fun aRegistryThatHasNotStarted_isRefused() {
        assertFailsWith<IllegalStateException> {
            ImplementationChecks.madeWithTheDatabase(ApiRegistry(Customers), setOf("ADMIN")) { databaseUses }
        }
    }

    @Test
    fun aRegistryWhoseConstructorsReadNothing_passes() {
        val registry = ApiRegistry(Customers).apply {
            register(CatalogQuery, { Answering(listOf("ball")) })
            register(PlaceOrder, { context -> context.requireRole(setOf("ADMIN")); Answering(7L) })
            requireExactly(listOf(CatalogQuery, PlaceOrder))
        }
        ImplementationChecks.assertMadeWithoutTheDatabase(registry, setOf("ADMIN")) { databaseUses }
        val failed = assertFailsWith<AssertionError> {
            ImplementationChecks.assertMadeWithoutTheDatabase(registry(), setOf("ADMIN")) { databaseUses }
        }
        assertEquals(6, failed.message!!.lines().size, failed.message)
    }
}
