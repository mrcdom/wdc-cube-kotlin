package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException

/**
 * What an implementation gets besides the action: the [caller] it runs for — the signed-in user, as the application
 * models it, resolved by the server from the session and never read from the request —, the client's address (over
 * REST, the connection's or a trusted proxy's `X-Real-IP`; in the process, whatever the runner was given, `null` when
 * none), and the headers it adds to the answer.
 */
class ApiContext<P : Any>(val caller: P?, val clientAddress: String?) {

    private val headers = LinkedHashMap<String, String>()

    /** The headers the implementation added. */
    val answerHeaders: Map<String, String> get() = headers

    /** Adds [name] to the answer: a real header over REST, in [br.com.wdc.framework.api.ApiReply.headers] in the process. */
    fun header(name: String, value: String) {
        headers[name] = value
    }

    /** The caller, for an implementation that needs one. Without one, [Api.Error.SESSION_EXPIRED]. */
    fun requireCaller(): P = caller ?: throw ApiException(Api.Error.SESSION_EXPIRED)
}

/**
 * The server's side of an action: what it does, for whom ([ApiContext.caller]). It decides who may do what for this
 * use, and reaches the repositories and services directly; it holds no state. It answers the body of the action's
 * answer, and the action makes its outcome of it.
 */
typealias ApiImpl<P, A, B> = suspend ApiContext<P>.(action: A) -> B

/**
 * The implementations of the server's actions, one per action. It is the only place that does an action: the
 * server's presenters ([LocalActionRunner]) and its REST routes (`framework-rest`) both come here, through
 * [ApiInvoker].
 *
 * @param P how the application models its caller (its signed-in user)
 */
class ApiRegistry<P : Any> {

    private val impls = LinkedHashMap<ActionContract<*, *, *>, Entry<P>>()

    /** Set by the first [requireExactly] that passes: from then on, the actions are what they are. */
    @Volatile
    private var started = false

    /** The contracts with an implementation, in registration order. */
    val contracts: List<ActionContract<*, *, *>> get() = impls.keys.toList()

    /**
     * What the action of [contract] does. One implementation per contract, registered before the registry starts
     * ([requireExactly]): one that comes later is refused, so what the server does is what it checked at start.
     *
     * @param ownTransactions the implementation of a write runs in no transaction of the invoker's: it opens its own,
     *   because some of its work must stay even when it fails (a refused sign-in still counts the failure and spends
     *   the nonce)
     */
    @Synchronized
    fun <A : ApiAction<O>, B, O> register(contract: ActionContract<A, B, O>, ownTransactions: Boolean = false, impl: ApiImpl<P, A, B>) {
        check(!started) { "The registry has started: $contract came too late" }
        require(contract !in impls) { "$contract already has an implementation" }
        @Suppress("UNCHECKED_CAST")
        impls[contract] = Entry(contract, impl as ApiImpl<P, Any?, Any?>, ownTransactions)
    }

    /**
     * Fails if one of [declared] has no implementation, an implementation is for a contract not declared there, a
     * contract is not sound ([ActionContract.validate]), or two contracts take the same method and route: the server
     * checks at start that it does every action its clients may call, and no other. Once it passes, the registry has
     * started, and takes no other implementation.
     */
    @Synchronized
    fun requireExactly(declared: Collection<ActionContract<*, *, *>>) {
        declared.forEach { it.validate() }
        val missing = declared.filter { it !in impls }.map { it.toString() }
        val extra = impls.keys.filter { it !in declared }.map { it.toString() }
        val twice = declared.groupBy { "${it.method} ${it.route.replace(VARIABLE, "{}")}" }.filterValues { it.size > 1 }.keys
        check(missing.isEmpty() && extra.isEmpty() && twice.isEmpty()) {
            buildString {
                append("The implementations do not match the declared actions.")
                if (missing.isNotEmpty()) append(" Without an implementation: ").append(missing.sorted())
                if (extra.isNotEmpty()) append(" Not declared: ").append(extra.sorted())
                if (twice.isNotEmpty()) append(" The same method and route twice: ").append(twice.sorted())
            }
        }
        started = true
    }

    internal fun entry(contract: ActionContract<*, *, *>): Entry<P> =
        impls[contract] ?: throw IllegalStateException("$contract has no implementation")

    internal class Entry<P : Any>(val contract: ActionContract<*, *, *>, val impl: ApiImpl<P, Any?, Any?>, val ownTransactions: Boolean)

    private companion object {
        val VARIABLE = Regex("\\{[A-Za-z][A-Za-z0-9]*\\}")
    }
}
