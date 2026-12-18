package br.com.wdc.framework.domain.action

import br.com.wdc.framework.commons.serialization.JsonStreamReader
import br.com.wdc.framework.commons.serialization.JsonStreamWriter
import br.com.wdc.framework.domain.exception.UnauthenticatedException
import br.com.wdc.framework.domain.transaction.TransactionService

/**
 * Runs actions for one caller. The presentation holds one per application — the caller is the application's signed-in
 * user —, and does not know whether the action runs in this process ([LocalActionRunner]) or on a server
 * ([HttpActionRunner]).
 */
interface ActionRunner {
    suspend fun <Q, R> run(action: Action<Q, R>, request: Q): R
}

/** Runs an action that takes no request. */
suspend fun <R> ActionRunner.run(action: Action<Unit, R>): R = run(action, Unit)

/**
 * What a handler gets besides the request: the [caller] the action runs for — the signed-in user, as the application
 * models it. Always there in an action that is not public; always `null` in a public one ([Action.public]).
 */
class ActionCall<P : Any>(val action: Action<*, *>, val caller: P?) {

    /** The caller, for a handler that reads it as not null. Without one, [UnauthenticatedException]. */
    fun requireCaller(): P = caller ?: throw UnauthenticatedException("Action ${action.path} requires a signed-in caller")
}

/** The server's side of an action: what it does, for whom ([ActionCall.caller]). */
typealias ActionHandler<P, Q, R> = suspend ActionCall<P>.(request: Q) -> R

/**
 * The handlers of the server's actions, one per action. It is the only place that does an action: the server's
 * presenters ([LocalActionRunner]) and its HTTP route (`framework-rest`) both come here, through [ActionInvoker].
 *
 * **The handler is where the access rule lives**: what it reads and writes is for [ActionCall.caller], the user
 * signed in, never for an id the request names. The repositories under it answer whatever they are asked.
 *
 * @param P how the application models its caller (its signed-in user)
 */
class ActionRegistry<P : Any> {

    private val handlers = LinkedHashMap<String, Entry<P>>()

    /** The registered actions, in registration order. */
    val actions: List<Action<*, *>> get() = handlers.values.map { it.action }

    /** Registers what [action] does. One handler per action (per path). */
    fun <Q, R> on(action: Action<Q, R>, handler: ActionHandler<P, Q, R>) {
        require(action.path !in handlers) { "Action ${action.path} already has a handler" }
        @Suppress("UNCHECKED_CAST")
        handlers[action.path] = Entry(action, handler as ActionHandler<P, Any?, Any?>)
    }

    /**
     * Fails if one of [declared] has no handler, or a handler is for an action not declared there: the server checks
     * at startup that it does every action its clients may call, and no other.
     */
    fun requireExactly(declared: Collection<Action<*, *>>) {
        val declaredPaths = declared.map { it.path }
        val twice = declaredPaths.groupBy { it }.filterValues { it.size > 1 }.keys
        val missing = declaredPaths.toSet() - handlers.keys
        val extra = handlers.keys - declaredPaths.toSet()
        // the same path declared again elsewhere is another declaration: the handler is not for it
        val other = declared.filter { it.path in handlers && handlers[it.path]!!.action !== it }.map { it.path }
        check(twice.isEmpty() && missing.isEmpty() && extra.isEmpty() && other.isEmpty()) {
            buildString {
                append("The action handlers do not match the declared actions.")
                if (twice.isNotEmpty()) append(" Declared twice: ").append(twice.sorted())
                if (missing.isNotEmpty()) append(" Without a handler: ").append(missing.sorted())
                if (extra.isNotEmpty()) append(" Not declared: ").append(extra.sorted())
                if (other.isNotEmpty()) append(" Handler for another declaration: ").append(other.sorted())
            }
        }
    }

    internal fun entry(action: Action<*, *>): Entry<P> {
        val entry = handlers[action.path] ?: throw IllegalStateException("Action ${action.path} has no handler")
        check(entry.action === action) { "Action ${action.path} is declared twice: the handler is for another declaration" }
        return entry
    }

    internal class Entry<P : Any>(val action: Action<*, *>, val handler: ActionHandler<P, Any?, Any?>)
}

/**
 * Does an action for a caller — the one path every call takes, from this process or over HTTP:
 *
 * 1. an action that is not [Action.public] without a caller is refused ([UnauthenticatedException]); a public one runs
 *    for nobody, whoever calls it;
 * 2. a [ActionKind.COMMAND] runs in a transaction (`required`) of the service [transactions] gives when it runs — all of
 *    it or nothing —; a [ActionKind.QUERY] runs without one of its own. Without a service (a test with no persistence),
 *    it runs directly;
 * 3. the handler's exception goes to the caller as it is: a declared failure is an [ActionException]. Over HTTP the
 *    client gets the exception for the answer's status, which is the same for what the server maps.
 *
 * Served over HTTP, a command runs in the request's transaction, and [transactions] must give the same service as the
 * API's, so the invoker's joins it.
 */
class ActionInvoker<P : Any>(
    private val registry: ActionRegistry<P>,
    private val transactions: () -> TransactionService? = { null },
) {
    /** [ActionRegistry.requireExactly] of the registry: what is served is what is done. */
    fun requireExactly(declared: Collection<Action<*, *>>) = registry.requireExactly(declared)

    suspend fun <Q, R> invoke(action: Action<Q, R>, request: Q, caller: P?): R {
        val entry = registry.entry(action)
        if (!action.public && caller == null) {
            throw UnauthenticatedException("Action ${action.path} requires a signed-in caller")
        }
        val call = ActionCall(action, if (action.public) null else caller)
        val service = if (action.kind == ActionKind.COMMAND) transactions() else null

        @Suppress("UNCHECKED_CAST")
        return if (service == null) {
            entry.handler(call, request) as R
        } else {
            service.required { entry.handler(call, request) } as R
        }
    }
}

/**
 * Runs actions in this process, for the caller [caller] gives at each call — the application's signed-in user. The
 * server's own presenters (a remote view) use it.
 *
 * The request and the response pass as they are, with no copy. With [throughCodecs], both are written and read back
 * through the action's codecs first, as over HTTP: a test runs in process and still proves the codecs.
 */
class LocalActionRunner<P : Any>(
    private val invoker: ActionInvoker<P>,
    private val throughCodecs: Boolean = false,
    private val caller: () -> P?,
) : ActionRunner {

    override suspend fun <Q, R> run(action: Action<Q, R>, request: Q): R {
        if (!throughCodecs) return invoker.invoke(action, request, caller())
        val received = copy(action.request, request)
        val response = invoker.invoke(action, received, caller())
        return copy(action.response, response)
    }

    private fun <T> copy(codec: ActionCodec<T>, value: T): T {
        val out = JsonStreamWriter()
        codec.write(out, value)
        return codec.read(JsonStreamReader(out.result()))
    }
}
