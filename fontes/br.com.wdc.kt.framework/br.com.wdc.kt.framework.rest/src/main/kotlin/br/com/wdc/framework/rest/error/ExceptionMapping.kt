package br.com.wdc.framework.rest.error

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.api.ApiErrorBody
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.server.DatabaseOutage
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.commons.serialization.JsonStreamWriter
import br.com.wdc.framework.rest.RawJson
import br.com.wdc.framework.domain.exception.AccessDeniedException
import br.com.wdc.framework.domain.exception.InvalidRequestException
import br.com.wdc.framework.domain.exception.NotFoundException
import br.com.wdc.framework.domain.exception.TransactionConflictException
import br.com.wdc.framework.domain.exception.TooManyRequestsException
import br.com.wdc.framework.domain.exception.UnauthenticatedException
import br.com.wdc.framework.rest.RequestContext
import br.com.wdc.framework.rest.security.AuthenticationException
import br.com.wdc.framework.rest.security.RateLimitedException
import io.javalin.http.HttpResponseException

/** Error response: status, body (serialized as a DTO; `null` = empty) and extra headers. */
data class ErrorResponse(val status: Int, val body: Any?, val headers: Map<String, String> = emptyMap())

/** Decides the response for an exception. `null` = "not mine": the lookup moves on to the superclass. */
fun interface ExceptionHandler<in E : Throwable> {
    fun handle(e: E, request: RequestContext): ErrorResponse?
}

/**
 * Exception-to-response map, configured by the application.
 *
 * The lookup goes from the exception's class to its superclasses (and each one's interfaces); the first handler
 * that returns a response wins. With none, [fallback] (500). Registered by default:
 *
 * | Exception | Status |
 * |---|---|
 * | `InvalidRequestException` (includes malformed parameters and bodies) | 400 |
 * | `AuthenticationException` (no credential, or credential refused) | `unauthenticatedStatus` (default 401) |
 * | `UnauthenticatedException` (an action that needs a caller, called without one) | `unauthenticatedStatus` |
 * | `ApiException` (an action's failure) | its `error.status`, with the body `{"code", "message", "params"}` (not [errorBody]) and `Retry-After` on a 429 with `seconds` |
 * | `AccessDeniedException` | 403 |
 * | `NotFoundException` | 404 |
 * | `TransactionConflictException` (a copy of a call still running, or whose answer was not kept) | 409 (`api.IN_PROGRESS`) |
 * | `TooManyRequestsException` | 429, with `Retry-After` when it knows the wait |
 * | `RateLimitedException` (per-minute limit) | 429, with `Retry-After` |
 * | Javalin's `HttpResponseException` | its status |
 * | The data out of reach (`OfflineException`, or a database connection that failed, anywhere in the causes: `DatabaseOutage`), when no handler above took it | [unavailable]: 503 |
 *
 * All but `ApiException` with the body from [errorBody] — by default the same `{"code", "message"}` an action's
 * failure has. Registering the same class again replaces the handler; a
 * handler of the application for a class the failure is (`Exception`, say) takes the data out of reach too.
 */
class ExceptionMapping {

    companion object {
        private val LOG = Log.getLogger("ExceptionMapping")

        /** `{"code", "message"}` for [status]: the [Api.Error] it means, with its text (a 400 keeps [detail]). */
        fun apiErrorBodyOf(status: Int, detail: String?): RawJson {
            val error = Api.Error.ofStatus(status)
            val message = if (error == Api.Error.INVALID_INPUT && !detail.isNullOrBlank()) detail else error.message
            val out = JsonStreamWriter()
            ApiErrorBody.write(out, ApiErrorBody(error.code, message))
            return RawJson(out.result())
        }
    }

    private val handlers = LinkedHashMap<Class<*>, ExceptionHandler<Throwable>>()

    /** Status for "no credential"; security adjusts it. */
    var unauthenticatedStatus: Int = 401

    /**
     * The body of the default errors. Default: the body of an action's failure, `{"code", "message"}`, with the
     * [Api.Error] the status means ([Api.Error.ofStatus]: 404 is `api.NOT_FOUND`, 405 `api.METHOD_NOT_ALLOWED`, 409
     * `api.IN_PROGRESS`…) and its own text — a refused request (400) keeps its detail, which says what to correct —:
     * every failure a client of the actions meets has a code, the pipeline's too.
     */
    var errorBody: (status: Int, message: String?, request: RequestContext) -> Any? = { status, message, _ -> apiErrorBodyOf(status, message) }

    /** Exception without a handler. Default: 500, with `errorBody(500, …)`. */
    var fallback: (Throwable, RequestContext) -> ErrorResponse = { _, request ->
        ErrorResponse(500, errorBody(500, Api.Error.INTERNAL.message, request))
    }

    /**
     * The data out of reach that no handler took (`DatabaseOutage.isOutage`): the client may try again. Default: 503,
     * with `errorBody(503, …)`: by default `api.UNAVAILABLE`.
     */
    var unavailable: (Throwable, RequestContext) -> ErrorResponse = { _, request ->
        ErrorResponse(Api.Error.UNAVAILABLE.status, errorBody(Api.Error.UNAVAILABLE.status, Api.Error.UNAVAILABLE.message, request))
    }

    init {
        status(InvalidRequestException::class.java, 400)
        on(AuthenticationException::class.java) { e, r -> ErrorResponse(unauthenticatedStatus, errorBody(unauthenticatedStatus, e.message, r)) }
        on(UnauthenticatedException::class.java) { e, r -> ErrorResponse(unauthenticatedStatus, errorBody(unauthenticatedStatus, e.message, r)) }
        on(ApiException::class.java) { e, _ ->
            // an action's failure is its own body, whatever the API's errorBody: what the action's client reads
            val out = JsonStreamWriter()
            ApiErrorBody.write(out, ApiErrorBody.of(e))
            val seconds = e.params["seconds"]
            val headers = if (e.error.status == 429 && seconds != null) mapOf("Retry-After" to seconds) else emptyMap()
            ErrorResponse(e.error.status, RawJson(out.result()), headers)
        }
        status(AccessDeniedException::class.java, 403)
        status(NotFoundException::class.java, 404)
        status(TransactionConflictException::class.java, 409)
        on(TooManyRequestsException::class.java) { e, r ->
            val retryAfter = e.retryAfterSeconds?.let { mapOf("Retry-After" to it.toString()) } ?: emptyMap()
            ErrorResponse(429, errorBody(429, e.message, r), retryAfter)
        }
        on(RateLimitedException::class.java) { e, r ->
            ErrorResponse(429, errorBody(429, e.message, r), mapOf("Retry-After" to e.retryAfterSeconds.toString()))
        }
        on(HttpResponseException::class.java) { e, r -> ErrorResponse(e.status, errorBody(e.status, e.message, r)) }
    }

    fun <E : Throwable> on(type: Class<E>, handler: ExceptionHandler<E>) {
        @Suppress("UNCHECKED_CAST")
        handlers[type] = handler as ExceptionHandler<Throwable>
    }

    inline fun <reified E : Throwable> on(handler: ExceptionHandler<E>) = on(E::class.java, handler)

    /** [type] answers [status], with the exception's message in [errorBody]. */
    fun status(type: Class<out Throwable>, status: Int) {
        on(type) { e, r -> ErrorResponse(status, errorBody(status, e.message, r)) }
    }

    /** Response for [e]. Never fails: an error inside a handler falls into [fallback] and is logged. */
    fun resolve(e: Throwable, request: RequestContext): ErrorResponse {
        try {
            for (type in hierarchy(e.javaClass)) {
                handlers[type]?.handle(e, request)?.let { return it }
            }
            // the data out of reach, wherever it was met — the token's session read before the route, too —: a client of
            // the actions is told to try again, not that the server failed
            if (DatabaseOutage.isOutage(e)) return unavailable(e, request)
        } catch (failure: Exception) {
            LOG.error("Failed to map exception ${e.javaClass.name}", failure)
        }
        return fallback(e, request)
    }

    private fun hierarchy(type: Class<*>): Sequence<Class<*>> = sequence {
        var current: Class<*>? = type
        val seen = HashSet<Class<*>>()
        while (current != null) {
            yield(current)
            for (i in current.interfaces) if (seen.add(i)) yield(i)
            current = current.superclass
        }
    }
}

/** Missing or malformed path, query or header parameter. 400 by the default mapping. */
open class RequestParameterException(val parameter: String, message: String) : InvalidRequestException(message)

/** Unreadable request body (malformed JSON, wrong type). 400 by the default mapping. */
open class RequestBodyException(message: String, cause: Throwable? = null) : InvalidRequestException(message) {
    init {
        cause?.let { initCause(it) }
    }
}
