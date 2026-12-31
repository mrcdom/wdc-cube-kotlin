package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.sample.CatalogQuery
import br.com.wdc.framework.api.sample.LogoQuery
import br.com.wdc.framework.api.sample.OrderForget
import br.com.wdc.framework.api.sample.OrderQuery
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Every implementation of a registry is made with no user, with no roles and with every role, and reads nothing. */
class ImplementationChecksTest {

    /** What a test's "database" counts: each time a constructor reaches it. */
    private var databaseUses = 0L

    private fun registry() = ApiRegistry(Customers).apply {
        // made with any context, and reads nothing
        register(CatalogQuery, { Answering(listOf("ball")) })
        // reads the database as it is made, whoever asks
        register(OrderQuery, { databaseUses++; Failing(IllegalStateException("not run")) })
        // refuses who holds no role; with every role, it goes on and reads
        register(LogoQuery, { context -> context.requireRole(setOf("ADMIN")); databaseUses++; Answering(ByteArray(0)) })
        // fails otherwise than by refusing
        register(OrderForget, { error("no store given") })
        requireExactly(listOf(CatalogQuery, OrderQuery, LogoQuery, OrderForget))
    }

    @Test
    fun aConstructorThatReads_orFailsOtherwiseThanByRefusing_isNamed_withTheContextThatReachesIt() {
        val problems = ImplementationChecks.madeWithTheDatabase(registry(), setOf("ADMIN", "CUSTOMER")) { databaseUses }
        assertEquals(
            listOf(
                "OrderQuery, made with no user, touched the database: a constructor reads only its context, and the " +
                    "reads are run's",
                "OrderQuery, made with a user with no roles, touched the database: a constructor reads only its " +
                    "context, and the reads are run's",
                "OrderQuery, made with a user with every role, touched the database: a constructor reads only its " +
                    "context, and the reads are run's",
                "LogoQuery, made with a user with every role, touched the database: a constructor reads only its " +
                    "context, and the reads are run's",
                "OrderForget, made with no user, failed: java.lang.IllegalStateException: no store given",
                "OrderForget, made with a user with no roles, failed: java.lang.IllegalStateException: no store given",
                "OrderForget, made with a user with every role, failed: java.lang.IllegalStateException: no store given",
            ),
            problems,
        )
    }

    @Test
    fun aRegistryWhoseConstructorsReadNothing_passes() {
        val registry = ApiRegistry(Customers).apply {
            register(CatalogQuery, { Answering(listOf("ball")) })
            register(LogoQuery, { context -> context.requireRole(setOf("ADMIN")); Answering(ByteArray(0)) })
            requireExactly(listOf(CatalogQuery, LogoQuery))
        }
        ImplementationChecks.assertMadeWithoutTheDatabase(registry, setOf("ADMIN")) { databaseUses }
        val failed = assertFailsWith<AssertionError> {
            ImplementationChecks.assertMadeWithoutTheDatabase(registry(), setOf("ADMIN")) { databaseUses }
        }
        assertTrue(failed.message!!.lines().size == 7, failed.message)
    }
}
