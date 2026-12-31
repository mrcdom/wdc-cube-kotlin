package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.commons.concurrent.ProgressSink
import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.domain.security.SecurityContext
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
 * its own ([ApiRegistry.register]'s `ownTransactions`). It answers the body of the action's answer alone (`null` for an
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
 * The implementations of the server's actions, one per action. It is the only place that does an action: the
 * server's presenters ([LocalActionRunner]) and its REST routes ([ApiDispatcher]) both come here, through
 * [ApiInvoker].
 *
 * ```
 * val registry = ApiRegistry { token -> sessions.userOf(token) }.apply {
 *     register(ProductQuery, ::ProductQueryImpl)
 *     register(PurchaseCreate, ::PurchaseCreateImpl)
 *     requireExactly(StoreApi.ALL)
 * }
 * ```
 *
 * @param authenticator what tells the user of an access token: the invoker asks it for every call that is not public,
 *   over REST and in the process alike
 */
class ApiRegistry(val authenticator: ApiAuthenticator) {

    private val impls = LinkedHashMap<ActionContract<*, *, *>, Entry>()

    /** Set by the first [requireExactly] that passes: from then on, the actions are what they are. */
    @Volatile
    private var started = false

    /** The contracts with an implementation, in registration order. */
    val contracts: List<ActionContract<*, *, *>> get() = impls.keys.toList()

    /**
     * What the action of [contract] does: [factory] makes its implementation for each call, with that call's context
     * (`register(ReceiptQuery, ::ReceiptQueryImpl)`). One implementation per contract, registered before the registry
     * starts ([requireExactly]): one that comes later is refused, so what the server does is what it checked at start.
     *
     * @param ownTransactions the implementation of a write runs in no transaction of the invoker's: it opens its own,
     *   because some of its work must stay even when it fails (a refused sign-in still counts the failure and spends
     *   the nonce)
     */
    @Synchronized
    fun <A : ApiAction<O>, B, O> register(
        contract: ActionContract<A, B, O>,
        factory: ApiCallFactory<A, B>,
        ownTransactions: Boolean = false,
    ) {
        check(!started) { "The registry has started: $contract came too late" }
        require(contract !in impls) { "$contract already has an implementation" }
        @Suppress("UNCHECKED_CAST")
        impls[contract] = Entry(contract, factory as ApiCallFactory<Any?, Any?>, ownTransactions)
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
        // an action reports what its contract declares, and the route of the tasks is no action's
        val reports = declared.filter { disagreesOnReports(it) }.map { it.toString() }
        val underTasks = declared
            .filter { it.route == Api.TASKS_ROUTE || it.route.startsWith(Api.TASKS_ROUTE + "/") }
            .map { it.toString() }
        check(missing.isEmpty() && extra.isEmpty() && twice.isEmpty() && reports.isEmpty() && underTasks.isEmpty()) {
            buildString {
                append("The implementations do not match the declared actions.")
                if (missing.isNotEmpty()) append(" Without an implementation: ").append(missing.sorted())
                if (extra.isNotEmpty()) append(" Not declared: ").append(extra.sorted())
                if (twice.isNotEmpty()) append(" The same method and route twice: ").append(twice.sorted())
                if (reports.isNotEmpty()) {
                    append(" An ApiAction.Reporting whose contract declares no reports, or reports declared by an")
                    append(" action that is not one: ").append(reports.sorted())
                }
                if (underTasks.isNotEmpty()) {
                    append(" A route under ${Api.TASKS_ROUTE}, where the tasks are followed: ")
                    append(underTasks.sorted())
                }
            }
        }
        started = true
    }

    /**
     * Whether [contract] and its action disagree on the reports: an [ApiAction.Reporting] (the class the contract is
     * the companion of) whose contract declares none, or a contract that declares them for an action that is not one.
     */
    private fun disagreesOnReports(contract: ActionContract<*, *, *>): Boolean {
        val action = contract::class.java.enclosingClass
        val reporting = action != null && ApiAction.Reporting::class.java.isAssignableFrom(action)
        return reporting != (contract.progress != null)
    }

    /** Whether [requireExactly] passed: what the registry holds is checked, and it takes no other implementation. */
    internal val isStarted: Boolean get() = started

    /**
     * The implementation of [contract], once the registry has started: what was not checked at start is done by none.
     *
     * @throws IllegalStateException before [requireExactly] passed, or for a contract with no implementation
     */
    internal fun entry(contract: ActionContract<*, *, *>): Entry {
        check(started) { "The registry has not started: requireExactly was not called, so $contract is done by none" }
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
