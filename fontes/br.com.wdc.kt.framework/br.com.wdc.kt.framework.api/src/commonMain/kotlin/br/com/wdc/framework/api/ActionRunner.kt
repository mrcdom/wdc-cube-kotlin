package br.com.wdc.framework.api

import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.commons.serialization.JsonStreamReader
import kotlin.time.TimeSource

/**
 * Runs actions for one presentation, which holds one: in the server's process (`LocalActionRunner`, of
 * `framework-api-server`) or over REST ([HttpActionRunner]). The presenter does not know which, and there is no state
 * of the actions anywhere else: each application is given its runner.
 */
interface ActionRunner {
    suspend fun <O> run(action: ApiAction<O>): O
}

/** One call of an action as it goes over the wire. */
class ApiCall(
    val method: HttpMethod,
    /** The path under the transport's server, with its query string: `/api/products/42`. */
    val uri: String,
    /** The body as JSON, or `null`. */
    val body: String?,
    /** The action runs without a session: the call goes without credentials. */
    val public: Boolean,
    /** The answer is bytes (`Accept: application/octet-stream`), not JSON. */
    val acceptsBytes: Boolean,
    /** The session's access token, to send as `Authorization: Bearer`; `null` on a public call, or with no session. */
    val accessToken: String? = null,
    /**
     * The id of the call, to send as [Api.REQUEST_ID_HEADER] on a write: made once per call, so the call sent again
     * after a renewal is the same call. `null`: the transport makes one.
     */
    val requestId: String? = null,
    /**
     * The language and time zone the call goes with, to send as `Accept-Language` and [Api.TIME_ZONE_HEADER] when it
     * tells them.
     */
    val locale: ClientLocale = ClientLocale.UNKNOWN,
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
 * Sends a call to the server: [ApiCall.accessToken] as `Authorization: Bearer` when there is one,
 * [ApiCall.requestId] as `X-Request-Id` on a write, [ApiCall.locale] as `Accept-Language` and `X-Time-Zone` when it
 * tells them, and throws when no answer came. The session and its renewal are the runner's ([HttpActionRunner]).
 */
interface ActionTransport {
    suspend fun send(call: ApiCall): ApiAnswer
}

/**
 * Runs actions over REST, under [basePath] of the transport's server: the action's route with its path and query
 * values, the body as JSON, the answer read through the action's codec and its outcome made of the reply, with the
 * server's time (`Server-Timing`) and the call's.
 *
 * A call that is not public goes with the [session]'s access token. One the server refuses as expired
 * (`api.SESSION_EXPIRED`) asks the session to renew it, once, and goes again with the new one; refused again, or with
 * no renewal, it fails as it was answered.
 *
 * A failure answers its body `{"code", "message", "params"}`, and is thrown again as an [ApiException] of the same
 * error when the action declares the code or it is one of [Api.Error]. The framework's server gives every failure a
 * code; one without — a proxy, or a server of another make — is the [Api.Error] whose status it has.
 * Any other failure is the server's mistake, or a mismatch between the two ends: a code the action does not declare,
 * or a failure without a code of no [Api.Error] status, is [Api.Error.INTERNAL], with what came in its message, for the
 * log; a gateway's answer without a code (502, 504) is [Api.Error.UNAVAILABLE]. A success whose body is not what the
 * action declares is [IllegalStateException].
 */
class HttpActionRunner(
    private val transport: ActionTransport,
    private val basePath: String = DEFAULT_BASE_PATH,
    /** The application's session, asked at each call: its holder may make it after the runner. */
    private val session: () -> ApiSession = { ApiSession.ANONYMOUS },
    /**
     * The language and time zone each call goes with, asked at each call: the client's (`app::clientLocale`) or the
     * user's stored preference, as the application decides.
     */
    private val locale: () -> ClientLocale = { ClientLocale.UNKNOWN },
) : ActionRunner {

    override suspend fun <O> run(action: ApiAction<O>): O {
        @Suppress("UNCHECKED_CAST")
        val contract = action.contract as ActionContract<ApiAction<O>, Any?, O>
        contract.validate()
        val request = ActionRequest()
        contract.write(request, action)
        val uri = basePath + request.uri(contract.route)
        // one id for the call, the one sent again after a renewal too: the server carries a write out once
        val requestId = if (contract.method.isWrite) newRequestId() else null
        val told = locale()
        fun callWith(token: String?) =
            ApiCall(contract.method, uri, request.bodyJson, contract.public, contract.answer.isBytes, token, requestId, told)
        val start = TimeSource.Monotonic.markNow()
        val current = session()
        val token = if (contract.public) null else current.accessToken
        var answer = transport.send(callWith(token))
        if (token != null && answer.status == Api.Error.SESSION_EXPIRED.status && sessionExpired(answer) && current.renew(token)) {
            answer = transport.send(callWith(current.accessToken))
        }
        val total = start.elapsedNow()
        if (answer.status !in 200..299) throw failure(contract, answer)
        val body = bodyOf(contract, answer)
        val timing = ApiTiming(ApiTiming.serverOf(answer.header(Api.SERVER_TIMING_HEADER)), total)
        return contract.outcome(ApiReply(body, timing, answer.headers))
    }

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

    /** Whether the server refused the call for its token: a 401 whose body says `api.SESSION_EXPIRED`. */
    private fun sessionExpired(answer: ApiAnswer): Boolean = try {
        ApiErrorBody.read(JsonStreamReader(answer.text())).code == Api.Error.SESSION_EXPIRED.code
    } catch (e: RuntimeException) {
        false
    }

    private fun failure(contract: ActionContract<*, *, *>, answer: ApiAnswer): RuntimeException {
        val body = try {
            ApiErrorBody.read(JsonStreamReader(answer.text()))
        } catch (e: RuntimeException) {
            null
        }
        // the wait a 429 names in its header, when its body does not (the pipeline's per-minute limit): a number of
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
    }
}

/** A new id of a call: random, so another client never guesses it. */
@OptIn(kotlin.uuid.ExperimentalUuidApi::class)
internal fun newRequestId(): String = kotlin.uuid.Uuid.random().toString()
