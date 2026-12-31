package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.commons.concurrent.ProgressSink
import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.domain.security.SecurityContext
import br.com.wdc.framework.domain.transaction.TransactionService
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/**
 * What an implementation gets besides the action: the [user] it runs for — the signed-in user, resolved by the server
 * from the session's access token ([ApiAuthenticator]) and never read from the request —, the client's address (over
 * REST, the connection's or a trusted proxy's `X-Real-IP`; in the process, whatever the runner was given, `null` when
 * none), the call's language and time zone, and the headers it adds to the answer.
 *
 * The [locale] holds both, always: the client's, as [ApiLocales] resolves them, or the server's defaults. They are the
 * client's input, for what the action shows — texts in the language, the day "today" is — and never for what it may
 * do.
 *
 * An action that reports how far it got reports through [progress]: the caller's sink, or one that drops every report
 * when nobody listens.
 */
class ApiContext(
    /** The signed-in user; `null` for a public action, which runs for nobody whoever calls it. */
    val user: SecurityContext?,
    val clientAddress: String?,
    val locale: ClientLocale = ApiLocales.DEFAULT.resolve(ClientLocale.UNKNOWN),
    /** The clock of "now"; [today] reads it in the call's [zone]. */
    val clock: Clock = ApiLocales.DEFAULT.clock,
    /** Where the implementation's reports go ([progress]): the caller's, or [ProgressSink.none] when nobody listens. */
    private val reports: ProgressSink<Any?> = ProgressSink.none(),
) {

    /** A context in what [locales] makes of what the client [told]. */
    constructor(
        user: SecurityContext?,
        clientAddress: String?,
        locales: ApiLocales,
        told: ClientLocale,
        reports: ProgressSink<Any?> = ProgressSink.none(),
    ) : this(user, clientAddress, locales.resolve(told), locales.clock, reports)

    /** The call's language: one tag. */
    val language: String get() = locale.language ?: "en-US"

    /** The call's time zone. */
    val zone: TimeZone get() = locale.zoneOr(TimeZone.UTC)

    /** The day it is in the call's time zone. */
    fun today(): LocalDate = clock.todayIn(zone)

    private val headers = LinkedHashMap<String, String>()

    /** The headers the implementation added. */
    val answerHeaders: Map<String, String> get() = headers

    /** Adds [name] to the answer: a real header over REST, in [br.com.wdc.framework.api.ApiReply.headers] in the process. */
    fun header(name: String, value: String) {
        headers[name] = value
    }

    /** The signed-in user, for an implementation that needs one. Without one, [Api.Error.SESSION_EXPIRED]. */
    fun requireUser(): SecurityContext = user ?: throw ApiException(Api.Error.SESSION_EXPIRED)

    /**
     * The signed-in user, who must hold one of [roles]: [Api.Error.SESSION_EXPIRED] when there is none,
     * [Api.Error.FORBIDDEN] when the user holds none of them. A role is only a name: what it allows is what the actions
     * that name it do.
     *
     * An action for some roles checks them first, before reading anything: a caller who may not run it learns nothing
     * about the data either (a row that does not exist is a refusal, not a "not found").
     */
    fun requireRole(roles: Collection<String>): SecurityContext {
        val signedIn = requireUser()
        if (roles.none { it in signedIn.roles }) {
            throw ApiException(Api.Error.FORBIDDEN)
        }
        return signedIn
    }

    /**
     * Where an action that reports how far it got reports, typed by the action: what it reports reaches the
     * caller that runs it with a sink — a presenter's delivery, in the same process, or a task over REST — and
     * nothing when the caller listens to nothing. [ProgressSink.wanted] is `false` once the caller no longer wants
     * the answer: a long implementation checks it and may stop, by throwing, which undoes a write's transaction.
     */
    fun <R> progress(@Suppress("UNUSED_PARAMETER") action: ApiAction.Reporting<*, R>): ProgressSink<R> = reports
}

/**
 * The implementation of an action on the server, made for one call, from its context: registered by its factory,
 * `register(ReceiptQuery, ::ReceiptQueryImpl)`, and made by whoever runs the action for each call. What belongs to the
 * call (the context, the repositories made of it, the user, the clock) is kept in its final fields, made in its
 * constructor, and its steps are its own functions that read them, with no parameter to hand them on.
 *
 * ```
 * private class ReceiptQueryImpl(context: ApiContext) : ApiCall<ReceiptQuery, Receipt> {
 *     private val userId = context.requireUser().userId
 *     private val purchases by lazy { PurchaseRepository.BEAN.get() }
 *
 *     override suspend fun run(action: ReceiptQuery): Receipt {
 *         ...
 *     }
 * }
 * ```
 *
 * It decides who may do what, for this use, and reaches the repositories and services itself. **Who may is decided in
 * the constructor**, which runs before the call's transaction is opened ([ApiInvoker]): an action for some roles starts
 * it with `context.requireRole(Xxx.ROLES)`, and one that acts for its user keeps `context.requireUser().userId` in a
 * final field made there, so a refusal opens no transaction. Both read only the context: the constructor keeps what it
 * makes of the context and reads nothing from the database; the reads are [run]'s. [ImplementationChecks] holds it for
 * every implementation of a registry, in one test. A write (an action called with `POST`, `PUT`, `PATCH` or `DELETE`)
 * runs inside the module's transaction, opened by whoever runs the implementation, unless it was registered as keeping
 * its own ([ApiRegistry.registerOwnTransactions]). It answers the body of the action's answer alone (`null` for an
 * action that answers none); the action's contract makes its outcome of it.
 *
 * Each action has a class of its own, never a lambda: the class names the action it does, holds the call's state in
 * its fields and is found by its name.
 *
 * @param A the action of the contract
 * @param B the body of the action's answer
 */
interface ApiCall<in A, out B> {

    /**
     * Runs the action. An expected failure is an [ApiException]; anything else reaches the
     * caller as [Api.Error.INTERNAL], with the detail only in the log.
     */
    suspend fun run(action: A): B
}

/** What makes the implementation of one call from that call's context: an [ApiCall]'s constructor, `::XxxImpl`. */
typealias ApiCallFactory<A, B> = (context: ApiContext) -> ApiCall<A, B>

/**
 * The implementations of the server's actions, one per action's contract. It is the only place that does an action:
 * the presenters that run in the server's process ([LocalActionRunner]) and the REST routes ([ApiDispatcher]) both
 * come here, through its [invoker].
 *
 * ```
 * val registry = ApiRegistry({ StoreTransactions.BEAN.get() }, authenticator)
 *     .register(ProductQuery, ::ProductQueryImpl)
 *     .register(PurchaseCreate, ::PurchaseCreateImpl)
 * registry.requireExactly(StoreApi.ALL)
 * ```
 *
 * An implementation is registered by its factory, which makes an [ApiCall] for each call from its context.
 * [requireExactly] starts it: from then on it takes no more implementations.
 *
 * @param transactions the transactions of the module the implementations write to
 * @param authenticator what tells the user of an access token: the invoker asks it for every call that is not public,
 *   over REST and in the process alike
 */
class ApiRegistry(
    private val transactions: () -> TransactionService,
    private val authenticator: ApiAuthenticator,
) {

    private val impls = LinkedHashMap<ActionContract<*, *, *>, Entry>()

    /** Made by the first [requireExactly] that passes: from then on, the actions are what they are. */
    @Volatile
    private var invoker: ApiInvoker? = null

    /** The contracts it does, in the order they were registered. */
    val contracts: List<ActionContract<*, *, *>>
        @Synchronized get() = impls.keys.toList()

    /**
     * Registers what the action of [contract] does, by a factory that makes its implementation for each call from the
     * call's context: `register(ReceiptQuery, ::ReceiptQueryImpl)`. What every call shares (a limit, a service) goes
     * in the factory: `register(SignIn, { context -> SignInImpl(limit, context) })`. One implementation per contract.
     * A write runs inside the module's transaction, opened before the implementation is made.
     *
     * @throws IllegalStateException when the contract already has one, or the registry has started
     */
    fun <A : ApiAction<O>, B, O> register(contract: ActionContract<A, B, O>, factory: ApiCallFactory<A, B>): ApiRegistry =
        put(contract, factory, ownTransactions = false)

    /**
     * Registers, as [register] does, the implementation of a write that keeps its own transactions and is run inside
     * none: one whose failure must leave records behind. A sign-in refused for a wrong password still counts the
     * failure and spends the nonce; a transaction around it would take both back. It is said here, where every action
     * that keeps its own is listed, because it is a fact of the action, known before its implementation is made.
     *
     * @throws IllegalStateException when the contract already has one, or the registry has started
     */
    fun <A : ApiAction<O>, B, O> registerOwnTransactions(
        contract: ActionContract<A, B, O>,
        factory: ApiCallFactory<A, B>,
    ): ApiRegistry = put(contract, factory, ownTransactions = true)

    @Synchronized
    private fun <A : ApiAction<O>, B, O> put(
        contract: ActionContract<A, B, O>,
        factory: ApiCallFactory<A, B>,
        ownTransactions: Boolean,
    ): ApiRegistry {
        check(invoker == null) { "The registry has started: $contract came too late" }
        check(contract !in impls) { "$contract already has an implementation" }
        @Suppress("UNCHECKED_CAST")
        impls[contract] = Entry(contract, factory as ApiCallFactory<Any?, Any?>, ownTransactions)
        return this
    }

    /**
     * Checks that the registry does every action of [declared], and no other, and starts it. It fails when one of
     * [declared] has no implementation, an implementation is for a contract not declared there, a contract is not
     * sound ([ActionContract.validate]), or two contracts take the same method and route.
     *
     * @return this registry, started
     */
    @Synchronized
    fun requireExactly(declared: Collection<ActionContract<*, *, *>>): ApiRegistry {
        declared.forEach { it.validate() }
        val missing = declared.filter { it !in impls }.mapTo(sortedSetOf()) { named(it) }
        val extra = impls.keys.filter { it !in declared }.mapTo(sortedSetOf()) { named(it) }
        val routes = LinkedHashMap<String, ActionContract<*, *, *>>()
        val twice = sortedSetOf<String>()
        for (contract in declared) {
            val key = "${contract.method} ${contract.route.replace(VARIABLE, "{}")}"
            val other = routes.putIfAbsent(key, contract)
            // the same contract listed twice is one action, not two at one route
            if (other != null && other != contract) twice += "$key (${actionNameOf(other)}, ${actionNameOf(contract)})"
        }
        // an action reports what its contract declares, and the route of the tasks is no action's
        val reports = declared.filter { disagreesOnReports(it) }.mapTo(sortedSetOf()) { named(it) }
        val underTasks = declared
            .filter { it.route == Api.TASKS_ROUTE || it.route.startsWith(Api.TASKS_ROUTE + "/") }
            .mapTo(sortedSetOf()) { named(it) }
        check(missing.isEmpty() && extra.isEmpty() && twice.isEmpty() && reports.isEmpty() && underTasks.isEmpty()) {
            buildString {
                append("The implementations do not match the declared actions.")
                if (missing.isNotEmpty()) append(" Without an implementation: ").append(missing)
                if (extra.isNotEmpty()) append(" Not declared: ").append(extra)
                if (twice.isNotEmpty()) append(" The same method and route twice: ").append(twice)
                if (reports.isNotEmpty()) {
                    append(" An ApiAction.Reporting whose contract declares no reports, or reports declared by an")
                    append(" action that is not one: ").append(reports)
                }
                if (underTasks.isNotEmpty()) {
                    append(" A route under ${Api.TASKS_ROUTE}, where the tasks are followed: ")
                    append(underTasks)
                }
            }
        }
        if (invoker == null) invoker = ApiInvoker(transactions, authenticator, LinkedHashMap(impls))
        return this
    }

    /**
     * What runs the implementations; the registry must have started ([requireExactly]).
     *
     * @throws IllegalStateException before [requireExactly] passed
     */
    fun invoker(): ApiInvoker = checkNotNull(invoker) { "The registry has not started: requireExactly was not called" }

    /**
     * Whether [contract] and its action disagree on the reports: an [ApiAction.Reporting] (the class the contract is
     * the companion of) whose contract declares none, or a contract that declares them for an action that is not one.
     */
    private fun disagreesOnReports(contract: ActionContract<*, *, *>): Boolean {
        val action = contract::class.java.enclosingClass
        val reporting = action != null && ApiAction.Reporting::class.java.isAssignableFrom(action)
        return reporting != (contract.progress != null)
    }

    /** [contract] as a failure of [requireExactly] names it: `DELETE /orders/{orderId} (OrderForget)`. */
    private fun named(contract: ActionContract<*, *, *>): String = "$contract (${actionNameOf(contract)})"

    /** The name of the action: the simple name of the class the contract is the companion of (`ProductQuery`). */
    private fun actionNameOf(contract: ActionContract<*, *, *>): String =
        contract::class.java.enclosingClass?.simpleName ?: contract::class.java.simpleName

    /** Whether [requireExactly] passed: what the registry holds is checked, and it takes no other implementation. */
    internal val isStarted: Boolean get() = invoker != null

    /**
     * The implementation of [contract], once the registry has started: what was not checked at start is done by none.
     *
     * @throws IllegalStateException before [requireExactly] passed, or for a contract with no implementation
     */
    internal fun entry(contract: ActionContract<*, *, *>): Entry {
        check(invoker != null) { "The registry has not started: requireExactly was not called, so $contract is done by none" }
        return impls[contract] ?: throw IllegalStateException("$contract has no implementation")
    }

    internal class Entry(
        val contract: ActionContract<*, *, *>,
        val factory: ApiCallFactory<Any?, Any?>,
        val ownTransactions: Boolean,
    )

    private companion object {
        val VARIABLE = Regex("\\{[A-Za-z][A-Za-z0-9]*\\}")
    }
}
