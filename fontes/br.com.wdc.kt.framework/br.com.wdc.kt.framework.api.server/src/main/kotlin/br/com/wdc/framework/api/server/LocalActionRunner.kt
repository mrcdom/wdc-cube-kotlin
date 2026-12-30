package br.com.wdc.framework.api.server

import kotlin.coroutines.cancellation.CancellationException
import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionProgress
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.ApiReply
import br.com.wdc.framework.api.ApiSession
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.commons.concurrent.ProgressSink
import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.commons.serialization.JsonStreamReader
import br.com.wdc.framework.commons.serialization.JsonStreamWriter
import kotlin.time.Clock
import kotlin.time.TimeSource

/**
 * Runs actions in the server's process, for the caller [caller] makes of the session's access token at each call —
 * the application's signed-in user. The server's own presenters (a remote view) hold one. The action's outcome is made by its contract, as over
 * REST, with the headers its implementation added and both times measured here.
 *
 * An action that is not public refused as expired (`api.SESSION_EXPIRED`) while the [session] has an access token asks
 * it to renew, once, and runs again for the caller of the new token, as [br.com.wdc.framework.api.HttpActionRunner]
 * does over REST.
 *
 * The action goes through its contract as over REST — the contract checked, the action written into its request, so
 * an action its contract cannot send fails here as it would in a client —, and then passes as it is, with the answer,
 * with no copy. With
 * [throughCodecs], both are copies made by the contract — the action read back from its request, the answer through
 * its codec —: a test runs in the process and still proves them.
 *
 * An action that reports how far it got, run with a sink, hands each report to the sink as the implementation gives
 * it, in the implementation's coroutine (with [throughCodecs], through the contract's codec of a report); the
 * implementation's `wanted` is the sink's.
 *
 * Given the application's [clock], an action runs at it ([ApiContext.clock], [ApiContext.today], in the call's time
 * zone): the presentation and the actions it runs in its process agree on "now", a test's fixed moment included.
 * Without one, at the server's ([ApiLocales.clock]). A runner over REST leaves it to the server: the client's clock
 * never travels.
 */
class LocalActionRunner<P : Any>(
    private val invoker: ApiInvoker<P>,
    private val throughCodecs: Boolean = false,
    /** The application's session, asked at each call: its holder may make it after the runner. */
    private val session: () -> ApiSession = { ApiSession.ANONYMOUS },
    /**
     * The address of the application's client, asked at each call, for what an action counts per address (the
     * sign-in's limit): a remote view gives its socket's. `null`, the default, for an application with no client
     * elsewhere.
     */
    private val clientAddress: () -> String? = { null },
    /**
     * The language and time zone the application's client told, asked at each call ([ApiInvoker.locales] makes the
     * call's of them): an application gives its own. Unknown, the default, for the server's.
     */
    private val locale: () -> ClientLocale = { ClientLocale.UNKNOWN },
    /**
     * The application's clock, asked at each call, so a clock a test fixes after the runner was made counts: an
     * application gives its own (`clock = { clock }`). `null`, the default, for the server's.
     */
    private val clock: () -> Clock? = { null },
    /** Who the token names (`null` for none, or for one that names no one): asked only for an action that is not public. */
    private val caller: (token: String?) -> P?,
) : ActionRunner {

    override suspend fun <O> run(action: ApiAction<O>): O = runWith(action, ProgressSink.none())

    override suspend fun <O, R> run(action: ApiAction.Reporting<O, R>, progress: ProgressSink<R>): O {
        @Suppress("UNCHECKED_CAST")
        val reports = action.contract.progress as ActionProgress<R>?
        val sink: ProgressSink<R> = when {
            reports == null -> ProgressSink.none()
            throughCodecs -> progress.from { value: R -> copyOf(reports, value) }
            else -> progress
        }
        // the implementation reports values of the action's own type: it is given the sink of that type
        @Suppress("UNCHECKED_CAST")
        return runWith(action, sink as ProgressSink<Any?>)
    }

    private suspend fun <O> runWith(action: ApiAction<O>, progress: ProgressSink<Any?>): O {
        @Suppress("UNCHECKED_CAST")
        val contract = action.contract as ActionContract<ApiAction<O>, Any?, O>
        val start = TimeSource.Monotonic.markNow()
        contract.validate()
        val request = ActionRequest()
        contract.write(request, action)
        val received = if (throughCodecs) received(contract, request) else action
        val current = session()
        val token = if (contract.public) null else current.accessToken
        val address = clientAddress()
        val told = locale()
        val now = clock()
        val answer = try {
            invoker.invoke(contract, received, callerOf(contract, token), address, told, progress, now)
        } catch (refused: ApiException) {
            if (refused.error != Api.Error.SESSION_EXPIRED || token == null || !current.renew(token)) throw refused
            invoker.invoke(contract, received, callerOf(contract, current.accessToken), address, told, progress, now)
        }
        val body = if (throughCodecs) copyAnswer(contract, answer.body) else answer.body
        // as over HTTP: an implementation that answered nothing where the action promises an answer is the server's
        // mistake, said here rather than as a null the caller's type does not admit
        check(body != null || contract.answer.isNone || contract.answer.type.isMarkedNullable) {
            "$contract answered nothing, and its answer is not optional"
        }
        return contract.outcome(ApiReply(body, ApiTiming(answer.time, start.elapsedNow()), answer.headers))
    }

    /**
     * Who calls, asked only for an action that is not public; what goes wrong finding out (a database that cannot be
     * reached) is answered as the action's own failure would be.
     */
    private fun callerOf(contract: ActionContract<*, *, *>, token: String?): P? {
        if (contract.public) return null
        return try {
            caller(token)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw invoker.failureOf(contract, e)
        }
    }

    private fun <O> received(contract: ActionContract<ApiAction<O>, Any?, O>, request: ActionRequest): ApiAction<O> {
        // as the server reads it: the values as text, the body as JSON
        val received = ActionRequest()
        request.path.forEach { (name, value) -> received.pathValue(name, value) }
        request.query.forEach { (name, value) -> received.queryValue(name, value) }
        received.bodyJson = request.bodyJson
        return contract.read(received)
    }

    /** [value] as the other end of REST reads it: written and read with the codec of a report. */
    private fun <R> copyOf(reports: ActionProgress<R>, value: R): R {
        val out = JsonStreamWriter()
        reports.codec.write(out, value)
        return reports.codec.read(JsonStreamReader(out.result()))
    }

    private fun copyAnswer(contract: ActionContract<*, Any?, *>, body: Any?): Any? {
        if (contract.answer.isBytes || contract.answer.isNone || body == null) return body
        val out = JsonStreamWriter()
        contract.answer.codec.write(out, body)
        return contract.answer.codec.read(JsonStreamReader(out.result()))
    }
}
