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

    /** The header with the time the server took to carry the action out: `action;dur=12.345` (milliseconds). */
    const val SERVER_TIMING_HEADER = "Server-Timing"

    /**
     * The failures every application shares. A client takes any of them from any action: the framework answers them
     * around the action too (no such route, a per-minute limit). An implementation answers one of
     * [declaredByTheAction] only when its action declares it: otherwise the server answers [INTERNAL].
     */
    enum class Error(override val status: Int, override val message: String, val declaredByTheAction: Boolean = false) : ApiError {
        /** No session, or one that ended: the presentation signs out. */
        SESSION_EXPIRED(401, "The session expired"),

        /** The caller may not do this. */
        FORBIDDEN(403, "Forbidden", declaredByTheAction = true),

        /** The request is not one the action takes. */
        INVALID_INPUT(400, "Invalid input"),

        /** No such action, or no such thing. */
        NOT_FOUND(404, "Not found", declaredByTheAction = true),

        /** The route is there, under another method. */
        METHOD_NOT_ALLOWED(405, "Method not allowed"),

        /** Too many calls: wait the `seconds` the params say, when they say. */
        TOO_MANY_REQUESTS(429, "Too many requests", declaredByTheAction = true),

        /** The server cannot reach what it needs (its database). */
        UNAVAILABLE(503, "Service unavailable"),

        /** Something the server did not expect: the detail is in its log only. */
        INTERNAL(500, "Internal server error"),
        ;

        override val subject: String get() = "api"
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
