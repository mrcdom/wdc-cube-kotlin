package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.commons.concurrent.ProgressSink
import br.com.wdc.framework.commons.locale.ClientLocale
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/**
 * What an implementation gets besides the action: the [caller] it runs for — the signed-in user, as the application
 * models it, resolved by the server from the session and never read from the request —, the client's address (over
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
class ApiContext<P : Any>(
    val caller: P?,
    val clientAddress: String?,
    val locale: ClientLocale = ApiLocales.DEFAULT.resolve(ClientLocale.UNKNOWN),
    /** The clock of "now"; [today] reads it in the call's [zone]. */
    val clock: Clock = ApiLocales.DEFAULT.clock,
    /** Where the implementation's reports go ([progress]): the caller's, or [ProgressSink.none] when nobody listens. */
    private val reports: ProgressSink<Any?> = ProgressSink.none(),
) {

    /** A context in what [locales] makes of what the client [told]. */
    constructor(
        caller: P?,
        clientAddress: String?,
        locales: ApiLocales,
        told: ClientLocale,
        reports: ProgressSink<Any?> = ProgressSink.none(),
    ) : this(caller, clientAddress, locales.resolve(told), locales.clock, reports)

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

    /** The caller, for an implementation that needs one. Without one, [Api.Error.SESSION_EXPIRED]. */
    fun requireCaller(): P = caller ?: throw ApiException(Api.Error.SESSION_EXPIRED)

    /**
     * Where an action that reports how far it got reports, typed by the action: what it reports reaches the
     * caller that runs it with a sink — a presenter's delivery, in the same process, or a task over REST — and
     * nothing when the caller listens to nothing. [ProgressSink.wanted] is `false` once the caller no longer wants
     * the answer: a long implementation checks it and may stop, by throwing, which undoes a write's transaction.
     */
    fun <R> progress(@Suppress("UNUSED_PARAMETER") action: ApiAction.Reporting<*, R>): ProgressSink<R> = reports
}

/**
 * The server's side of an action: what it does, for whom ([ApiContext.caller]). It decides who may do what for this
 * use, and reaches the repositories and services directly. It answers the body of the action's answer, and the action
 * makes its outcome of it.
 *
 * The lambda runs once for each call, with that call's context, and the registry keeps nothing a call left in it. An
 * implementation whose steps share what belongs to the call — the caller, the repositories it reaches, what it made of
 * the request — makes an object for the call in it, which keeps those in its fields, so that no step takes them as
 * parameters only to hand them on:
 * ```
 * register(ReceiptQuery) { action -> ReceiptQueryCall(this).run(action) }
 *
 * private class ReceiptQueryCall(context: ApiContext<StoreCaller>) {
 *     private val userId = context.requireCaller().userId
 *     private val purchases by lazy { PurchaseRepository.BEAN.get() }
 *
 *     suspend fun run(action: ReceiptQuery): Receipt {
 *         // reads the caller's purchase of that id, in steps over the fields
 *     }
 * }
 * ```
 * The object is made where the lambda runs: a write's inside the call's transaction ([ApiInvoker]), unless the write
 * opens its own (`ownTransactions`), so its constructor may read. It goes with the call. A short implementation stays
 * the lambda.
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

    internal fun entry(contract: ActionContract<*, *, *>): Entry<P> =
        impls[contract] ?: throw IllegalStateException("$contract has no implementation")

    internal class Entry<P : Any>(val contract: ActionContract<*, *, *>, val impl: ApiImpl<P, Any?, Any?>, val ownTransactions: Boolean)

    private companion object {
        val VARIABLE = Regex("\\{[A-Za-z][A-Za-z0-9]*\\}")
    }
}
