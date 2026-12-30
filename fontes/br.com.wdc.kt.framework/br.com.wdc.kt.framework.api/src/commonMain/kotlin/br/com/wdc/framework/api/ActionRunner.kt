package br.com.wdc.framework.api

import br.com.wdc.framework.commons.concurrent.ProgressSink
import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.commons.serialization.JsonStreamReader
import br.com.wdc.framework.commons.serialization.JsonStreamWriter
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Runs actions for one presentation, which holds one: in the server's process (`LocalActionRunner`, of
 * `framework-api-server`) or over REST ([HttpActionRunner]). The presenter does not know which, and there is no state
 * of the actions anywhere else: each application is given its runner.
 */
interface ActionRunner {
    suspend fun <O> run(action: ApiAction<O>): O

    /**
     * Runs an action that reports how far it got, handing its reports to [progress] while it runs, and telling the
     * implementation whether the answer is still wanted ([ProgressSink.wanted]). A runner that cannot follow the
     * reports runs the action as `run(action)` does: no report comes.
     *
     * @param progress where the reports go: a presenter passes its delivery's (`Delivery.Progress`), and the reports
     *   reach it guarded as its own are
     * @return the action's `Outcome`
     */
    suspend fun <O, R> run(action: ApiAction.Reporting<O, R>, progress: ProgressSink<R>): O = run(action)
}

/** One call of an action as it goes over the wire, before the credentials ([SessionTransport] adds them). */
class ActionCall(
    val method: HttpMethod,
    /** The path under the transport's server, with its query string: `/api/products/42`. */
    val uri: String,
    /** The body as JSON, or `null`. */
    val body: String?,
    /** The action runs without a session: the call goes without credentials. */
    val public: Boolean,
    /** The answer is bytes (`Accept: application/octet-stream`), not JSON. */
    val acceptsBytes: Boolean,
    /** Whether the call asks to be answered with a task to follow ([Api.PREFER_HEADER]: [Api.RESPOND_ASYNC]). */
    val prefersTask: Boolean = false,
)

/** What a call answered: its status, its body as bytes and its headers. */
class ApiAnswer(val status: Int, val body: ByteArray, headers: Map<String, String> = emptyMap()) {
    /** The headers, by lower-case name. */
    val headers: Map<String, String> = headers.mapKeys { it.key.lowercase() }

    /** The body as text. */
    fun text(): String = body.decodeToString()

    /** The header [name], whatever its case. */
    fun header(name: String): String? = headers[name.lowercase()]
}

/**
 * Sends a call of an [HttpActionRunner] to the server and gives back its answer, whatever its status; throws when no
 * answer came. It owns the credentials: the [SessionTransport] sends the session's token on a call that is not public,
 * renews the token once when it is refused, names the client and each write, and tells the client's language and time
 * zone. A test may give one of its own, to answer the runner as a server would.
 */
interface ActionTransport {
    suspend fun send(call: ActionCall): ApiAnswer
}

/**
 * Runs actions over REST, through an [ActionTransport], under [basePath] of the transport's server: the action's route
 * with its path and query values, the body as JSON, the answer read through the action's codec and its outcome made of
 * the reply, with the server's time (`Server-Timing`) and the call's. It knows no session: the credentials, their
 * renewal, the client's id, the call's and its language are the transport's ([SessionTransport]).
 *
 * A failure answers its body `{"code", "message", "params"}`, and is thrown again as an [ApiException] of the same
 * error when the action declares the code or it is one of [Api.Error]. The framework's server gives every failure a
 * code; one without — a proxy, or a server of another make — is the [Api.Error] whose status it has.
 * Any other failure is the server's mistake, or a mismatch between the two ends: a code the action does not declare,
 * or a failure without a code of no [Api.Error] status, is [Api.Error.INTERNAL], with what came in its message, for the
 * log; a gateway's answer without a code (502, 504) is [Api.Error.UNAVAILABLE]. A success whose body is not what the
 * action declares is [IllegalStateException].
 *
 * An action that reports how far it got ([ApiAction.Reporting]), run with a sink that listens
 * ([ProgressSink.listens]: not [ProgressSink.none], nor a sink made from it), asks for a task ([Api.PREFER_HEADER]: [Api.RESPOND_ASYNC]) and follows it at the `Location`
 * the server gave: it looks once soon after the start ([FIRST_LOOK]), then every [pollInterval], hands each new report
 * to the sink, and once the task is done makes the `Outcome` of its answer as a call answered at once does. It sees
 * the last report each time it looks: reports made between two looks are merged, and those made just before the task
 * is done come with no look, since its answer comes instead. A look refused for now (`429`, `503`) is tried again
 * after its `Retry-After`, up to [LOOKS_REFUSED] times in a row. On any way out but the answer — the sink no longer
 * wanted, the caller's coroutine cancelled, a failure — it tells the server (`DELETE`, best effort); the first two
 * throw a [CancellationException].
 */
class HttpActionRunner(
    private val transport: ActionTransport,
    private val basePath: String = DEFAULT_BASE_PATH,
    /** How long it waits between two looks at a task. */
    val pollInterval: Duration = POLL_INTERVAL,
) : ActionRunner {

    /**
     * The runner of an application: each call through [http], with the credentials of the [session] and a client id
     * of its own, made here, and in the language and time zone [locale] gives ([SessionTransport]).
     *
     * @param session the application's session, asked at each call: its holder may make it after the runner
     * @param locale the language and time zone each call goes with, asked at each call: the client's
     *   (`app::clientLocale`) or the user's stored preference, as the application decides
     */
    constructor(
        http: ApiTransport,
        session: () -> ApiSession,
        locale: () -> ClientLocale = { ClientLocale.UNKNOWN },
        basePath: String = DEFAULT_BASE_PATH,
        pollInterval: Duration = POLL_INTERVAL,
    ) : this(SessionTransport(http, session, locale = locale), basePath, pollInterval)

    override suspend fun <O> run(action: ApiAction<O>): O = runWith<O, Nothing>(action, null)

    override suspend fun <O, R> run(action: ApiAction.Reporting<O, R>, progress: ProgressSink<R>): O =
        runWith(action, progress)

    private suspend fun <O, R> runWith(action: ApiAction<O>, progress: ProgressSink<R>?): O {
        @Suppress("UNCHECKED_CAST")
        val contract = action.contract as ActionContract<ApiAction<O>, Any?, O>
        contract.validate()
        val request = ActionRequest()
        contract.write(request, action)
        val uri = basePath + request.uri(contract.route)
        @Suppress("UNCHECKED_CAST")
        val reports = if (progress == null) null else contract.progress as ActionProgress<R>?
        val start = TimeSource.Monotonic.markNow()
        // a sink that listens to nothing asks for no task: the action answers when it is done
        val prefersTask = reports != null && progress!!.listens
        var answer = exchange(contract, contract.method, uri, request.bodyJson, prefersTask)
        if (prefersTask) answer = follow(contract, reports!!, progress!!, answer)
        val total = start.elapsedNow()
        if (answer.status !in 200..299) throw failure(contract, answer)
        val body = bodyOf(contract, answer)
        val timing = ApiTiming(ApiTiming.serverOf(answer.header(Api.SERVER_TIMING_HEADER)), total)
        return contract.outcome(ApiReply(body, timing, answer.headers))
    }

    /** Sends one call of [contract]'s: without credentials when the action is public, as the transport sees. */
    private suspend fun exchange(
        contract: ActionContract<*, *, *>,
        method: HttpMethod,
        uri: String,
        body: String?,
        prefersTask: Boolean = false,
    ): ApiAnswer = transport.send(ActionCall(method, uri, body, contract.public, contract.answer.isBytes, prefersTask))

    /**
     * Follows the task [first] started, while it answers `202`: each new report goes to [progress], and the answer of
     * the action, once it is done, is returned as it came.
     */
    private suspend fun <R> follow(
        contract: ActionContract<*, *, *>,
        reports: ActionProgress<R>,
        progress: ProgressSink<R>,
        first: ApiAnswer,
    ): ApiAnswer {
        var answer = first
        var where: String? = null
        var lastReport: String? = null
        var looks = 0
        var refused = 0
        var answered = false
        try {
            while (true) {
                if (answer.status == 202) {
                    refused = 0
                    val current = taskOf(contract, reports, answer)
                    where = where ?: locationOf(answer, current.id)
                    val report = current.report
                    if (report != null) {
                        // the task tells its last report each time: a report that did not change is not handed again
                        val out = JsonStreamWriter()
                        reports.codec.write(out, report.value)
                        val json = out.result()
                        if (json != lastReport) {
                            lastReport = json
                            progress.report(report.value)
                        }
                    }
                    if (!progress.wanted) throw CancellationException("$contract is no longer wanted")
                    delay(if (looks++ == 0) minOf(FIRST_LOOK, pollInterval) else pollInterval)
                } else if (where != null && answer.status in REFUSED_FOR_NOW && refused++ < LOOKS_REFUSED) {
                    // the server, or a proxy, asks to wait: the task is still there
                    delay(maxOf(pollInterval, retryAfterOf(answer)))
                } else {
                    // refused once too often, it is no answer of the task's: the server is told all the same
                    answered = answer.status !in REFUSED_FOR_NOW
                    return answer
                }
                if (!progress.wanted) throw CancellationException("$contract is no longer wanted")
                answer = exchange(contract, HttpMethod.GET, checkNotNull(where), null)
            }
        } finally {
            // no longer wanted, the caller went away, or a failure: the server is told, and its implementation may stop
            val task = where
            if (!answered && task != null) withContext(NonCancellable) { stop(contract, task) }
        }
    }

    /**
     * Where the task is followed: the `Location` the server gave, from where [basePath] begins in it (the transport's
     * server may already hold a context the server's path names too), or, without one, under [basePath].
     */
    private fun locationOf(answer: ApiAnswer, id: String): String {
        val location = answer.header("Location")?.substringBefore('?')
        val mount = location?.lastIndexOf(basePath + Api.TASKS_ROUTE + "/") ?: -1
        return if (location != null && mount >= 0) location.substring(mount) else "$basePath${Api.TASKS_ROUTE}/$id"
    }

    /** The wait a refused look names in `Retry-After` (whole seconds, at most [LONGEST_RETRY]); none, zero. */
    private fun retryAfterOf(answer: ApiAnswer): Duration {
        val seconds = answer.header("Retry-After")?.trim()?.takeIf { RETRY_AFTER_SECONDS.matches(it) }?.toLong()
        return (seconds ?: 0L).seconds.coerceAtMost(LONGEST_RETRY)
    }

    /** Tells the server the task is no longer wanted; one that cannot be told drops the task once it is done. */
    private suspend fun stop(contract: ActionContract<*, *, *>, where: String) {
        try {
            exchange(contract, HttpMethod.DELETE, where, null)
        } catch (unreachable: Exception) {
            // the server drops the task once it is done and its time is up: nothing else to do
        }
    }

    /** The task a `202` tells: its id, and its last report (`null` for none yet). */
    private fun <R> taskOf(contract: ActionContract<*, *, *>, reports: ActionProgress<R>, answer: ApiAnswer): Task<R> {
        var id: String? = null
        var report: Report<R>? = null
        try {
            val input = JsonStreamReader(answer.text())
            input.beginObject()
            while (input.hasNext()) {
                when (input.nextName()) {
                    "task" -> id = Codecs.nullable(Codecs.STRING).read(input)
                    "progress" -> report = if (Codecs.isNull(input)) null else Report(reports.codec.read(input))
                    else -> input.skipValue()
                }
            }
            input.endObject()
        } catch (e: RuntimeException) {
            throw IllegalStateException("$contract answered 202 with what is not a task: ${e.message}", e)
        }
        if (id.isNullOrBlank()) throw IllegalStateException("$contract answered 202 without a task")
        return Task(id, report)
    }

    /** A task as a `202` tells it. */
    private class Task<R>(val id: String, val report: Report<R>?)

    /** A report as a task tells it: a box, so that a `null` report is told from none. */
    private class Report<R>(val value: R)

    private fun bodyOf(contract: ActionContract<*, *, *>, answer: ApiAnswer): Any? {
        val codec = contract.answer.codec
        return when {
            contract.answer.isBytes -> answer.body
            contract.answer.isNone -> Unit
            answer.status == 204 || answer.body.isEmpty() -> {
                check(codec is Codecs.Nullable<*>) { "$contract answered no body, and its answer is not optional" }
                null
            }
            else -> try {
                codec.read(JsonStreamReader(answer.text()))
            } catch (e: RuntimeException) {
                throw IllegalStateException("$contract answered a body that is not what it declares: ${e.message}", e)
            }
        }
    }

    private fun failure(contract: ActionContract<*, *, *>, answer: ApiAnswer): RuntimeException {
        val body = try {
            ApiErrorBody.read(JsonStreamReader(answer.text()))
        } catch (e: RuntimeException) {
            null
        }
        // the wait a 429 names in its header, when its body does not (a proxy's limit, before the server): a number of
        // seconds only; a date, or anything else, says nothing the presentation reads as a wait
        val retryAfter = answer.header("Retry-After")?.trim()?.takeIf { RETRY_AFTER_SECONDS.matches(it) }
        fun paramsOf(error: ApiError, params: Map<String, String>) =
            if (error == Api.Error.TOO_MANY_REQUESTS && retryAfter != null && "seconds" !in params) params + ("seconds" to retryAfter) else params
        if (body != null) {
            val error = contract.error(body.code)
                ?: return ApiException(Api.Error.INTERNAL, "$contract answered ${body.code}, which the action does not declare: ${body.message}")
            return ApiException(error, body.message, paramsOf(error, body.params))
        }
        val error = Api.Error.entries.firstOrNull { it.status == answer.status }
            ?: return ApiException(
                if (answer.status in GATEWAY_FAILURES) Api.Error.UNAVAILABLE else Api.Error.INTERNAL,
                "$contract answered ${answer.status} without a failure body",
            )
        return ApiException(error, answer.text().takeIf { it.isNotBlank() }?.take(200), paramsOf(error, emptyMap()))
    }

    companion object {
        /** A gateway's answers when the server is out of reach, but for 503, which is already [Api.Error.UNAVAILABLE]. */
        private val GATEWAY_FAILURES = setOf(502, 504)

        /** A `Retry-After` the client reads: a whole number of seconds, of at most nine digits. */
        private val RETRY_AFTER_SECONDS = Regex("[0-9]{1,9}")

        /** Where the server's actions are, unless said otherwise. */
        const val DEFAULT_BASE_PATH = "/api"

        /** How long a runner waits between two looks at a task, unless made with another. */
        val POLL_INTERVAL: Duration = 250.milliseconds

        /** How soon after the start a runner looks at a task the first time: a fast action answers by then. */
        val FIRST_LOOK: Duration = 50.milliseconds

        /** How many looks at a task in a row may be refused for now (`429`, `503`) before the refusal is the answer. */
        const val LOOKS_REFUSED = 5

        /** The longest wait a refused look's `Retry-After` is taken for: a longer one is waited this long. */
        val LONGEST_RETRY: Duration = 30.seconds

        /** What a look at a task may be answered while the server, or a proxy, asks to wait. */
        private val REFUSED_FOR_NOW = setOf(429, 503)
    }
}
