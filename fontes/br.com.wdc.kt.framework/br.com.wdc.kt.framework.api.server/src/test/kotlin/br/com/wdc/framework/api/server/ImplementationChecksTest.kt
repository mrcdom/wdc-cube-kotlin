package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.sample.CatalogQuery
import br.com.wdc.framework.api.sample.LogoQuery
import br.com.wdc.framework.api.sample.OrderForget
import br.com.wdc.framework.api.sample.OrderQuery
import br.com.wdc.framework.api.sample.PlaceOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The guard over every implementation of a registry: made with the contexts the invoker makes — a public action's with
 * no user, any other's with a user who holds no role and with one who holds every role —, none touches the database;
 * refusing is allowed, failing otherwise is not.
 */
class ImplementationChecksTest {

    private val roles = setOf("ADMIN", "CUSTOMER")

    /** What a test's "database" counts: each time a constructor reaches it. */
    private var uses = 0L

    private val read = "touched the database: a constructor reads only its context, and the reads are run's"

    /** A started registry of what [registrations] register. */
    private fun registry(registrations: ApiRegistry.() -> Unit) = ApiRegistry(Customers).apply {
        registrations()
        requireExactly(contracts)
    }

    @Test
    fun implementationsThatRefuseOrReadOnlyTheContext_pass() {
        val registry = registry {
            register(PlaceOrder, { context -> context.requireRole(setOf("ADMIN")); Answering(1L) })
            register(CatalogQuery, { Answering(listOf("ball")) })
        }

        assertEquals(listOf(), ImplementationChecks.madeWithTheDatabase(registry, roles) { uses })
        ImplementationChecks.assertMadeWithoutTheDatabase(registry, roles) { uses }
    }

    @Test
    fun oneThatReadsInItsConstructor_isNamed_forEachContext() {
        val registry = registry {
            // a read the constructor should leave to run: a public action's, and another's
            register(LogoQuery, { uses++; Answering(ByteArray(0)) })
            register(OrderQuery, { uses++; Failing(IllegalStateException("not run")) })
        }

        val problems = ImplementationChecks.madeWithTheDatabase(registry, roles) { uses }

        assertEquals(3, problems.size)
        assertTrue(problems[0].endsWith(", made with no user, $read"), problems[0])
        assertTrue(", made with a user with no roles, touched the database" in problems[1], problems[1])
        val failure = assertFailsWith<AssertionError> {
            ImplementationChecks.assertMadeWithoutTheDatabase(registry, roles) { uses }
        }
        assertEquals(problems.joinToString("\n"), failure.message)

        // one line each, naming the action and the context
        assertEquals(
            listOf(
                "LogoQuery, made with no user, $read",
                "OrderQuery, made with a user with no roles, $read",
                "OrderQuery, made with a user with every role, $read",
            ),
            problems,
        )
    }

    @Test
    fun aReadPastTheRoleCheck_isReached_byTheUserWithEveryRole() {
        val registry = registry {
            register(PlaceOrder, { context -> context.requireRole(setOf("ADMIN")); uses++; Answering(1L) })
        }

        val problems = ImplementationChecks.madeWithTheDatabase(registry, roles) { uses }

        assertEquals(1, problems.size)
        assertTrue(", made with a user with every role, touched the database" in problems[0], problems[0])
    }

    @Test
    fun oneThatFailsOtherwiseThanByRefusing_isNamed() {
        val registry = registry {
            register(OrderForget, { throw IllegalStateException("no shelf") })
            // an Error, as a TODO() throws, is a failure too
            register(OrderQuery, { TODO("no store given") })
        }

        val problems = ImplementationChecks.madeWithTheDatabase(registry, roles) { uses }

        assertEquals(4, problems.size)
        assertTrue(
            problems[0].endsWith(", made with a user with no roles, failed: java.lang.IllegalStateException: no shelf"),
            problems[0],
        )
        val todo = "kotlin.NotImplementedError: An operation is not implemented: no store given"
        assertEquals("OrderQuery, made with a user with every role, failed: $todo", problems[3])
    }

    @Test
    fun aRegistryThatHasNotStarted_isRefused() {
        assertFailsWith<IllegalStateException> {
            ImplementationChecks.madeWithTheDatabase(ApiRegistry(Customers), roles) { uses }
        }
    }
}
