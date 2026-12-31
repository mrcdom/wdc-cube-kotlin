package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.sample.CatalogQuery
import br.com.wdc.framework.api.sample.OrderForget
import br.com.wdc.framework.api.sample.OrderQuery
import br.com.wdc.framework.api.sample.PlaceOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The guard over every implementation of a registry, made as the invoker makes it: a public action's with no user, any
 * other's with a user who holds no role and with one who holds every role. None touches the database; refusing is
 * allowed, failing otherwise is not.
 */
class ImplementationChecksTest {

    private val roles = setOf("ADMIN", "CUSTOMER")

    /** What a test's "database" counts: each time a constructor reaches it. */
    private var uses = 0L

    private val read = "touched the database: a constructor reads only its context, and the reads are run's"

    /** A started registry of what [registrations] register. */
    private fun registry(registrations: ApiRegistry.() -> Unit) = ApiRegistry({ DirectTransactions }, Customers).apply {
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
            register(OrderQuery, {
                uses++ // a read the constructor should leave to run
                Failing(IllegalStateException("not run"))
            })
        }

        val problems = ImplementationChecks.madeWithTheDatabase(registry, roles) { uses }

        assertEquals(2, problems.size)
        assertTrue(problems[0].endsWith(", made with a user with no roles, $read"), problems[0])
        assertTrue(", made with a user with every role, touched the database" in problems[1], problems[1])
        val failure = assertFailsWith<AssertionError> {
            ImplementationChecks.assertMadeWithoutTheDatabase(registry, roles) { uses }
        }
        assertEquals(problems.joinToString("\n"), failure.message)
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
        }

        val problems = ImplementationChecks.madeWithTheDatabase(registry, roles) { uses }

        assertEquals(2, problems.size)
        assertTrue(
            problems[0].endsWith(", made with a user with no roles, failed: java.lang.IllegalStateException: no shelf"),
            problems[0],
        )
    }

    @Test
    fun anErrorInAConstructor_isNamedToo() {
        val registry = registry {
            register(OrderForget, { throw AssertionError("no shelf") })
        }

        val problems = ImplementationChecks.madeWithTheDatabase(registry, roles) { uses }

        assertEquals(2, problems.size)
        assertTrue(
            problems[0].endsWith(", made with a user with no roles, failed: java.lang.AssertionError: no shelf"),
            problems[0],
        )
    }

    @Test
    fun aPublicAction_isMadeWithNoUserOnly_andAnyOther_onlyForAUser() {
        val made = ArrayList<String>()
        val registry = registry {
            register(CatalogQuery, { context ->
                made += "public, " + if (context.user == null) "no user" else "a user"
                Answering(listOf("ball"))
            })
            register(OrderQuery, { context ->
                made += "not public, " + if (context.user == null) "no user" else "a user"
                Failing(IllegalStateException("not run"))
            })
        }

        assertEquals(listOf(), ImplementationChecks.madeWithTheDatabase(registry, roles) { uses })
        assertEquals(listOf("public, no user", "not public, a user", "not public, a user"), made)
    }

    @Test
    fun aRegistryThatHasNotStarted_isRefused() {
        val registry = ApiRegistry({ DirectTransactions }, Customers).apply {
            register(OrderQuery, { Failing(IllegalStateException("not run")) })
        }

        val refused = assertFailsWith<IllegalStateException> {
            ImplementationChecks.madeWithTheDatabase(registry, roles) { uses }
        }
        assertTrue("The registry has not started" in refused.message!!, refused.message)
    }
}
