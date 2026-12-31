package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.domain.security.SecurityContext
import kotlin.coroutines.cancellation.CancellationException

/**
 * What a test checks of every implementation a registry holds, at once: that making it touches no database. The
 * invoker makes an implementation before it opens the call's transaction, so the constructor decides who may, reading
 * only the context, and reads nothing ([ApiCall]). Each implementation is made with the contexts the invoker makes for
 * it: a public action's with no user (the invoker gives it none); any other's with a user who holds no role, and with
 * a user who holds every role of the application, who goes past each role check to the end of the constructor (the
 * invoker refuses a call with no user before it makes the implementation). It may refuse (an [ApiException]) or be
 * made, and each time `databaseUses` must not move. The registry must have started ([ApiRegistry.requireExactly]), so
 * every implementation the application declares is checked.
 *
 * ```
 * ImplementationChecks.assertMadeWithoutTheDatabase(registry, Role.entries.map { it.name }) {
 *     transactions.transactionsBegun + connections.connectionsAcquired
 * }
 * ```
 *
 * `databaseUses` counts what reaches the database: the transactions begun
 * (`TransactionServiceImpl.transactionsBegun`) and the connections statements asked for
 * (`TransactionAwareConnectionProvider.connectionsAcquired`).
 */
object ImplementationChecks {

    /** A user the application does not know, who holds [roles]. */
    private class Holding(override val roles: Set<String>) : SecurityContext {
        override val userId: Long get() = Long.MAX_VALUE
        override val userName: String get() = if (roles.isEmpty()) "a-user-with-no-roles" else "a-user-with-every-role"

        override fun writeExternal(out: ExtensibleObjectOutput) {
            out.beginObject()
            out.name("userId").value(userId)
            out.endObject()
        }

        override fun readExternal(input: ExtensibleObjectInput) {
            throw UnsupportedOperationException("A checked user is made by the check, not read")
        }
    }

    /**
     * The implementations of [registry] that touched the database, or failed otherwise than by refusing, when made with
     * the contexts the invoker makes ([ImplementationChecks]), [everyRole] being the application's roles: one line
     * each, naming the action and the context.
     *
     * @throws IllegalStateException when [registry] has not started
     */
    fun madeWithTheDatabase(registry: ApiRegistry, everyRole: Collection<String>, databaseUses: () -> Long): List<String> {
        check(registry.isStarted) {
            "The registry has not started: requireExactly was not called, so it may hold fewer implementations than " +
                "the application declares"
        }
        val public = listOf<Pair<String, SecurityContext?>>("no user" to null)
        val signedIn = listOf<Pair<String, SecurityContext?>>(
            "a user with no roles" to Holding(emptySet()),
            "a user with every role" to Holding(everyRole.toSet()),
        )
        val out = ArrayList<String>()
        for (contract in registry.contracts) {
            val action = contract::class.java.enclosingClass?.simpleName ?: contract.toString()
            val factory = registry.entry(contract).factory
            for ((who, user) in if (contract.public) public else signedIn) {
                check(out, action, who, databaseUses) { factory(ApiContext(user, "127.0.0.1")) }
            }
        }
        return out
    }

    /** Fails, naming each, unless no implementation of [registry] touches the database when it is made. */
    fun assertMadeWithoutTheDatabase(registry: ApiRegistry, everyRole: Collection<String>, databaseUses: () -> Long) {
        val problems = madeWithTheDatabase(registry, everyRole, databaseUses)
        if (problems.isNotEmpty()) throw AssertionError(problems.joinToString("\n"))
    }

    private fun check(out: MutableList<String>, action: String, who: String, databaseUses: () -> Long, make: () -> Unit) {
        val before = databaseUses()
        try {
            make()
        } catch (_: ApiException) {
            // refusing who asks is what the constructor is for
        } catch (e: CancellationException) {
            // the coroutine's, not the implementation's
            throw e
        } catch (e: OutOfMemoryError) {
            // the JVM's, not the implementation's
            throw e
        } catch (e: Throwable) {
            // an Error too (an assert, a class that cannot load, a TODO()): named with its action, as any other failure
            out += "$action, made with $who, failed: $e"
            return
        }
        if (databaseUses() != before) {
            out += "$action, made with $who, touched the database: a constructor reads only its context, and the " +
                "reads are run's"
        }
    }
}
