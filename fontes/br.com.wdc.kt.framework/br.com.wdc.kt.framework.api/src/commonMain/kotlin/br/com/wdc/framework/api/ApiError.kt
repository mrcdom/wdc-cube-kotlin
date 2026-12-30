package br.com.wdc.framework.api

import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput

/**
 * A failure an action may answer: an item of an enum, one per subject (`PurchaseStructs.Error`), with the HTTP
 * [status] it is answered with and a [message] for a log. Its [code] — the subject and the item's name,
 * `purchase.INVALID_ITEM` — is what a client compares and what a presentation turns into a text of its catalog.
 *
 * ```kotlin
 * enum class Error(override val status: Int, override val message: String) : ApiError {
 *     INVALID_ITEM(400, "A line of the purchase is not one that can be bought");
 *     override val subject get() = "purchase"
 * }
 * ```
 *
 * The failures the framework answers by itself are [Api.Error]'s, and need not be declared; of those, the ones that
 * come from an action's implementation ([Api.Error.declaredByTheAction]) are declared by the action that answers them.
 */
interface ApiError {
    /** The subject the failure belongs to, lower camel case: `purchase`; `api` for [Api.Error]. */
    val subject: String

    /** The item's name, upper snake case: `INVALID_ITEM`. An enum gives its own. */
    val name: String

    /** The HTTP status it is answered with. */
    val status: Int

    /** What it means, for a log: never something the caller may not know. */
    val message: String

    /** `subject.NAME`: what crosses the wire. */
    val code: String get() = "$subject.$name"
}

/** What the actions of every application share. */
object Api {

    /** The header with the id of a call: a write sent again with the same id is carried out once. */
    const val REQUEST_ID_HEADER = "X-Request-Id"

    /**
     * The header with the id of the client, at most [CLIENT_ID_MAX_LENGTH] characters: with no user,
     * it is the owner of a write's kept answer (never the address).
     */
    const val CLIENT_ID_HEADER = "X-Client-Id"

    /** The longest [CLIENT_ID_HEADER] a server takes. */
    const val CLIENT_ID_MAX_LENGTH = 64

    /**
     * The header of the client's time zone, an IANA id (`America/Sao_Paulo`) or an offset (`-03:00`), sent with
     * `Accept-Language`: what the action shows, its "today", is in the client's.
     */
    const val TIME_ZONE_HEADER = "X-Time-Zone"

    /** The header with the time the server took to carry the action out: `action;dur=12.345` (milliseconds). */
    const val SERVER_TIMING_HEADER = "Server-Timing"

    /**
     * The header a client sends, [RESPOND_ASYNC], to ask that an action that reports how far it got
     * ([ApiAction.Reporting]) answer at once with a task to follow, instead of when it is done (RFC 7240).
     */
    const val PREFER_HEADER = "Prefer"

    /** The preference of [PREFER_HEADER] that asks for a task. */
    const val RESPOND_ASYNC = "respond-async"

    /**
     * Where the tasks are followed, under the API's base: `GET /tasks/{task}` answers `202` with the last report while
     * it runs, then the action's own answer; `DELETE /tasks/{task}` says it is no longer wanted. No action's route
     * starts with it.
     */
    const val TASKS_ROUTE = "/tasks"

    /**
     * The failures every application shares. A client takes any of them from any action: the framework answers them
     * around the action too (no such route, a body past the server's limit, a user past its tasks). An implementation answers one of
     * [declaredByTheAction] only when its action declares it: otherwise the server answers [INTERNAL].
     */
    enum class Error(override val status: Int, override val message: String, val declaredByTheAction: Boolean = false) : ApiError {
        /** No session, or one that ended: the presentation signs out. */
        SESSION_EXPIRED(401, "The session is over. Sign in again to go on."),

        /** The caller may not do this. */
        FORBIDDEN(403, "You may not do this.", declaredByTheAction = true),

        /** The request is not one the action takes. */
        INVALID_INPUT(400, "The request has an invalid value."),

        /** No such action, or no such thing. */
        NOT_FOUND(404, "What the request asks for was not found.", declaredByTheAction = true),

        /** The route is there, under another method. */
        METHOD_NOT_ALLOWED(405, "The action on this route does not answer to this method."),

        /**
         * A copy of this call (the same `X-Request-Id`) is still being carried out, or its answer could not be kept:
         * the client sends it again later.
         */
        IN_PROGRESS(409, "A copy of this request is still being carried out. Send it again later."),

        /** Too many calls: wait the `seconds` the params say, when they say. */
        TOO_MANY_REQUESTS(429, "Too many requests. Wait and try again.", declaredByTheAction = true),

        /** The server cannot reach what it needs (its database). */
        UNAVAILABLE(503, "The service is unavailable now. Try again in a moment."),

        /** Something the server did not expect: the detail is in its log only. */
        INTERNAL(500, "Something went wrong on the server."),
        ;

        override val subject: String get() = "api"

        companion object {
            /**
             * The failure a status answered around an action means: what the framework's pipeline answers with no
             * failure of its own to give (no such route, a refused credential); [INTERNAL] for a status none means.
             */
            fun ofStatus(status: Int): Error = when (status) {
                400, 413 -> INVALID_INPUT
                401 -> SESSION_EXPIRED
                403 -> FORBIDDEN
                404 -> NOT_FOUND
                405 -> METHOD_NOT_ALLOWED
                409 -> IN_PROGRESS
                429 -> TOO_MANY_REQUESTS
                502, 503, 504 -> UNAVAILABLE
                else -> INTERNAL
            }
        }
    }
}

/**
 * A failure an action answers ([ApiError]). The server throws it; over REST it travels as [ApiErrorBody], and the
 * client throws it again — with the same [error] — when the action declared it or it is one of [Api.Error].
 *
 * @param params values the message of the presentation may use (`seconds`, for [Api.Error.TOO_MANY_REQUESTS])
 */
open class ApiException(
    val error: ApiError,
    message: String? = null,
    val params: Map<String, String> = emptyMap(),
    cause: Throwable? = null,
) : RuntimeException(message ?: error.message, cause) {

    /** [ApiError.code] of [error]. */
    val code: String get() = error.code

    override fun toString(): String = "ApiException(${error.code}): $message"
}

/** A failure on the wire: `{"code": "purchase.INVALID_ITEM", "message": "...", "params": {...}}`. */
data class ApiErrorBody(val code: String, val message: String?, val params: Map<String, String> = emptyMap()) {

    companion object Codec : JsonCodec<ApiErrorBody> {
        override fun write(out: ExtensibleObjectOutput, value: ApiErrorBody) {
            out.beginObject()
            out.name("code").value(value.code)
            value.message?.let { out.name("message").value(it) }
            if (value.params.isNotEmpty()) {
                out.name("params").beginObject()
                for ((name, param) in value.params) out.name(name).value(param)
                out.endObject()
            }
            out.endObject()
        }

        override fun read(input: ExtensibleObjectInput): ApiErrorBody {
            var code: String? = null
            var message: String? = null
            val params = LinkedHashMap<String, String>()
            input.beginObject()
            while (input.hasNext()) {
                when (input.nextName()) {
                    "code" -> code = Codecs.nullable(Codecs.STRING).read(input)
                    "message" -> message = Codecs.nullable(Codecs.STRING).read(input)
                    "params" -> if (!Codecs.isNull(input)) {
                        input.beginObject()
                        while (input.hasNext()) {
                            val name = input.nextName()
                            params[name] = input.nextString()
                        }
                        input.endObject()
                    }
                    else -> input.skipValue()
                }
            }
            input.endObject()
            return ApiErrorBody(code ?: throw IllegalArgumentException("A failure without a code"), message, params)
        }

        /** The body of [exception]. */
        fun of(exception: ApiException) = ApiErrorBody(exception.code, exception.message, exception.params)
    }
}
