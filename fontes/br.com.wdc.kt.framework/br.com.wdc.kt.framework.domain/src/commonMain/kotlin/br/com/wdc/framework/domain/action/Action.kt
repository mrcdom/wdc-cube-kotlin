package br.com.wdc.framework.domain.action

import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.domain.exception.BusinessException
import kotlin.reflect.KType
import kotlin.reflect.typeOf

/**
 * One use case the server offers its clients, declared once and shared by both sides: what it is called, what it
 * takes, what it gives back and how it can fail. The presentation never reaches the data any other way.
 *
 * The same declaration runs inside the server ([LocalActionRunner], with the caller of the session) and from a client
 * over HTTP ([HttpActionRunner], `POST <base><path>` with the request as the body): both end in the same
 * [ActionInvoker], so the caller is checked, the transaction opened and the errors told the same way.
 *
 * ```kotlin
 * object PurchaseActions {
 *     val create = Action.command<NewPurchase, Long>(
 *         path = "/purchase/create",
 *         summary = "Buys the items of the cart",
 *         request = NewPurchase.CODEC,
 *         response = ActionCodec.long,
 *         errors = listOf(EMPTY_CART),
 *     )
 * }
 * val id = app.actions.run(PurchaseActions.create, NewPurchase(items))
 * ```
 *
 * @param Q the request
 * @param R the response
 */
class Action<Q, R> internal constructor(
    /**
     * The action's address under the actions' base, `/` first: `/purchase/create`. It names the action: letters, digits,
     * `-` and `_`, in segments separated by `/`.
     */
    val path: String,
    val kind: ActionKind,
    /** One line, for whoever reads the API's description. */
    val summary: String,
    val request: ActionCodec<Q>,
    val response: ActionCodec<R>,
    /** The type of the request, for the API's description; [Unit] = no body. */
    val requestType: KType,
    /** The type of the response, for the API's description; [Unit] = no body. */
    val responseType: KType,
    /**
     * Runs for nobody: no one needs to be signed in (a sign-in, a public catalog), and the handler gets no caller even
     * when someone is — the same in process and over HTTP, where a public action goes without the session.
     */
    val public: Boolean,
    /** The failures the action declares: a client knows them by [ActionError.code] ([ActionException]). */
    val errors: List<ActionError>,
) {
    init {
        require(PATH.matches(path)) { "An action's path is /segment[/segment…], each of letters, digits, - and _: '$path'" }
        val codes = errors.map { it.code }
        require(codes.size == codes.toSet().size) { "Action $path declares the same error code twice: $codes" }
    }

    /** The declared error with [code], if any. */
    fun error(code: String): ActionError? = errors.firstOrNull { it.code == code }

    override fun toString(): String = "$kind $path"

    companion object {
        private val PATH = Regex("(/[A-Za-z0-9_-]+)+")

        /**
         * An action that only reads: it runs with no transaction of its own, so a failure has nothing to undo, and a
         * client may repeat it.
         */
        inline fun <reified Q, reified R> query(
            path: String,
            summary: String,
            request: ActionCodec<Q>,
            response: ActionCodec<R>,
            public: Boolean = false,
            errors: List<ActionError> = emptyList(),
        ): Action<Q, R> = create(path, ActionKind.QUERY, summary, request, response, typeOf<Q>(), typeOf<R>(), public, errors)

        /**
         * An action that changes data: it runs in one transaction (`required`), all of it or nothing, and over HTTP a
         * call is carried out once however many times it arrives (the client names each call).
         */
        inline fun <reified Q, reified R> command(
            path: String,
            summary: String,
            request: ActionCodec<Q>,
            response: ActionCodec<R>,
            public: Boolean = false,
            errors: List<ActionError> = emptyList(),
        ): Action<Q, R> = create(path, ActionKind.COMMAND, summary, request, response, typeOf<Q>(), typeOf<R>(), public, errors)

        @PublishedApi
        internal fun <Q, R> create(
            path: String,
            kind: ActionKind,
            summary: String,
            request: ActionCodec<Q>,
            response: ActionCodec<R>,
            requestType: KType,
            responseType: KType,
            public: Boolean,
            errors: List<ActionError>,
        ): Action<Q, R> = Action(path, kind, summary, request, response, requestType, responseType, public, errors)
    }
}

/** What an action does to the data, which decides how it runs. */
enum class ActionKind {
    /** Reads: no transaction of its own. */
    QUERY,

    /** Writes: one transaction, carried out once per call. */
    COMMAND,
}

/**
 * A failure an action declares: a stable [code] the client compares, and the HTTP [status] it is answered with. A
 * presentation turns the code into a message in the user's language; the server's message goes to the client too,
 * for a log, so it says nothing the caller may not know.
 *
 * The status is the caller's (4xx), but not 401 or 429: a client renews its session on a 401 and waits on a 429, so a
 * declared failure with either would be taken for something else. A declared 403, 404 or 409 is told apart from the
 * framework's own by its code.
 */
class ActionError(val code: String, val status: Int = 400) {
    init {
        require(code.isNotBlank() && code.none { it.isWhitespace() }) { "An error code is one word: '$code'" }
        require(status in 400..499 && status != 401 && status != 429) {
            "A declared error is the caller's (4xx), and neither 401 nor 429: $status"
        }
    }

    override fun equals(other: Any?): Boolean = other is ActionError && other.code == code && other.status == status

    override fun hashCode(): Int = code.hashCode() * 31 + status

    override fun toString(): String = "$code ($status)"
}

/**
 * A declared failure of an action ([Action.errors]). Thrown by the handler; over HTTP the client gets the same
 * exception, with the same [error], when the action declares it — one it does not declare arrives as the exception for
 * its status.
 */
open class ActionException(val error: ActionError, message: String? = null) : BusinessException(message ?: error.code)

/**
 * Writes and reads one value of an action, the same on every platform: the streaming API of `framework-commons`,
 * without reflection.
 */
interface ActionCodec<T> {

    /** Writes [value] as one JSON value (an object, usually). */
    fun write(out: ExtensibleObjectOutput, value: T)

    /** Reads one value from the current position. A name it does not know is skipped. */
    fun read(input: ExtensibleObjectInput): T

    companion object {
        /** No value: written as `{}`, and any object is read as nothing. */
        val unit: ActionCodec<Unit> = object : ActionCodec<Unit> {
            override fun write(out: ExtensibleObjectOutput, value: Unit) {
                out.beginObject().endObject()
            }

            override fun read(input: ExtensibleObjectInput) {
                input.beginObject()
                while (input.hasNext()) {
                    input.nextName()
                    input.skipValue()
                }
                input.endObject()
            }
        }

        val long: ActionCodec<Long> = object : ActionCodec<Long> {
            override fun write(out: ExtensibleObjectOutput, value: Long) {
                out.value(value)
            }

            override fun read(input: ExtensibleObjectInput): Long = input.nextLong()
        }

        val string: ActionCodec<String> = object : ActionCodec<String> {
            override fun write(out: ExtensibleObjectOutput, value: String) {
                out.value(value)
            }

            override fun read(input: ExtensibleObjectInput): String = input.nextString()
        }

        val boolean: ActionCodec<Boolean> = object : ActionCodec<Boolean> {
            override fun write(out: ExtensibleObjectOutput, value: Boolean) {
                out.value(value)
            }

            override fun read(input: ExtensibleObjectInput): Boolean = input.nextBoolean()
        }

        /** A value that may be absent: `null` in the JSON. */
        fun <T : Any> nullable(codec: ActionCodec<T>): ActionCodec<T?> = object : ActionCodec<T?> {
            override fun write(out: ExtensibleObjectOutput, value: T?) {
                if (value == null) out.nullValue() else codec.write(out, value)
            }

            override fun read(input: ExtensibleObjectInput): T? =
                if (input.peek() == br.com.wdc.framework.commons.serialization.SerializationToken.NULL) input.nextNull() else codec.read(input)
        }

        /** A list of values: a JSON array. */
        fun <T> list(codec: ActionCodec<T>): ActionCodec<List<T>> = object : ActionCodec<List<T>> {
            override fun write(out: ExtensibleObjectOutput, value: List<T>) {
                out.beginArray()
                value.forEach { codec.write(out, it) }
                out.endArray()
            }

            override fun read(input: ExtensibleObjectInput): List<T> {
                val list = ArrayList<T>()
                input.beginArray()
                while (input.hasNext()) list.add(codec.read(input))
                input.endArray()
                return list
            }
        }
    }
}
