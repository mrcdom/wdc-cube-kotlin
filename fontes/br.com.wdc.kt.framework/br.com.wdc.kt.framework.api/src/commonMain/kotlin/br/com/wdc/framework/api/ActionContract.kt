package br.com.wdc.framework.api

import br.com.wdc.framework.commons.lang.SortTerm
import br.com.wdc.framework.commons.serialization.JsonStreamReader
import br.com.wdc.framework.commons.serialization.JsonStreamWriter
import kotlin.reflect.KType
import kotlin.reflect.typeOf

/** The HTTP method of an action, which says what it guarantees. */
enum class HttpMethod {
    /** Reads: no transaction of its own; a client may repeat it. */
    GET,

    /** Writes, as do the others: one transaction, carried out once per call (`X-Request-Id`). */
    POST,
    PUT,
    PATCH,
    DELETE,
    ;

    /** Whether it changes data. */
    val isWrite: Boolean get() = this != GET
}

/**
 * Something a presenter asks of the server: an instance of a class of the API's contract, with the request as its
 * fields, whose [contract] says how it goes over REST. It runs in the server's process when the server runs it, and
 * over REST otherwise — the presenter does not know which ([ActionRunner]).
 *
 * ```kotlin
 * data class ProductQuery(val productId: Long) : ApiAction<ProductQuery.Outcome> {
 *     override val contract get() = Contract
 *
 *     data class Outcome(val product: ProductItem, val timing: ApiTiming)
 *
 *     companion object Contract : ActionContract<ProductQuery, ProductItem, Outcome>(
 *         HttpMethod.GET, "/products/{productId}", "product", "One product",
 *         answer = answer(ProductItem.Codec), errors = listOf(ProductStructs.Error.NOT_FOUND),
 *     ) {
 *         private val productId = path("productId", ParamType.LONG, "The product")
 *         override fun write(request: ActionRequest, action: ProductQuery) { request[productId] = action.productId }
 *         override fun read(request: ActionRequest) = ProductQuery(request[productId])
 *         override fun outcome(reply: ApiReply<ProductItem>) = Outcome(reply.body, reply.timing)
 *     }
 * }
 *
 * val product = app.actions.run(ProductQuery(id)).product
 * ```
 *
 * @param O what [ActionRunner.run] answers: the action's `Outcome`, its body and timing
 */
interface ApiAction<O> {
    val contract: ActionContract<*, *, O>

    /**
     * An action whose implementation reports how far it got while it runs: a value of type [R], which its contract
     * declares (`reports(codec, type, doc)`). The implementation reports through `progress(action)` of its context; a
     * caller that wants the reports runs it with [ActionRunner.run] and a sink: in the server's process they come as
     * the implementation gives them, over REST as a task the runner follows. Run without a sink, it answers as any
     * action does, and its reports go nowhere.
     *
     * @param O the action's `Outcome`
     * @param R what the implementation reports
     */
    interface Reporting<O, R> : ApiAction<O>
}

/**
 * How an action goes over REST, declared once and read by both sides: its [method] and [route], the path and query
 * parameters and the body its fields go in ([write], [read]), the [answer]'s codec, the failures it may answer, and
 * how its outcome is made of the reply ([outcome]). Each is one straight line: a variation is another action.
 *
 * The server serves it at its route under the API's base (`/api`), and checks at start that each contract is sound:
 * the route's `{variables}` are its path parameters, a `GET` has no body.
 *
 * @param A the action
 * @param B the body of the answer (`Unit` for none, `ByteArray` for bytes)
 * @param O the action's outcome
 */
abstract class ActionContract<A : ApiAction<O>, B, O>(
    val method: HttpMethod,
    /** Under the API's base, `/` first, with `{name}` for a path parameter: `/products/{productId}`. */
    val route: String,
    /** The subject the action belongs to, as its errors' ([ApiError.subject]): `product`. Its tag in the API's description. */
    val subject: String,
    /** One line, for whoever reads the API's description. */
    val summary: String,
    val answer: ActionAnswer<B>,
    errors: List<ApiError> = emptyList(),
    /** Runs without a session (a sign-in, an image): the implementation gets no caller. */
    val public: Boolean = false,
    /** More about it, for the API's description. */
    val description: String? = null,
    /**
     * Whether a copy of a write gets the first one's answer, kept by the server, instead of being carried out again
     * (`X-Request-Id`). `false` for a write whose answer must never be given twice — one that gives credentials (a
     * sign-in, a renewal): a copy of it, captured or not, runs again, and its own one-time checks refuse it.
     */
    val keepsAnswer: Boolean = true,
) {
    /** The failures the action declares; of [Api.Error]'s, those the framework answers by itself need no declaring. */
    val errors: List<ApiError> = errors.toList()

    private val declared = ArrayList<ActionParam<*>>()

    /** The path and query parameters, in declaration order. */
    val params: List<ActionParam<*>> get() = declared

    /** The body, when the action has one. */
    var body: ActionBody<*>? = null
        private set

    /**
     * What it reports while it runs; `null` when it reports nothing. Over REST, a request that prefers an answer later
     * ([Api.PREFER_HEADER]: [Api.RESPOND_ASYNC]) is then answered with a task that carries the reports.
     */
    var progress: ActionProgress<*>? = null
        private set

    /** Puts [action]'s fields where they go: `request[param] = value`, `request.body(body, value)`. */
    abstract fun write(request: ActionRequest, action: A)

    /** The action of a request: `Action(request[param], request.body(body))`. */
    abstract fun read(request: ActionRequest): A

    /** The outcome of the reply: `Outcome(reply.body, reply.timing)`. */
    abstract fun outcome(reply: ApiReply<B>): O

    /** A path parameter: [name] is a `{variable}` of the route. */
    protected fun <T : Any> path(name: String, type: ParamType<T>, doc: String): ActionParam<T> =
        add(ActionParam.Single(name, ParamLocation.PATH, type, doc, required = true))

    /** A query parameter that may be absent. */
    protected fun <T : Any> query(name: String, type: ParamType<T>, doc: String): ActionParam<T?> =
        add(ActionParam.Optional(name, type, doc))

    /** A query parameter sent once per value (`?productId=1&productId=2`); none is an empty list. */
    protected fun <T : Any> queryList(name: String, type: ParamType<T>, doc: String): ActionParam<List<T>> =
        add(ActionParam.Many(name, type, doc))

    /**
     * A list's order: terms over [fields] ([ParamType.sortOf]), sent once each (`?sort=UNIT_PRICE:desc&sort=NAME`), at
     * most [max]; none is an empty list. A field [fields] does not have, another direction or more terms is
     * [Api.Error.INVALID_INPUT], before the implementation.
     */
    protected fun <F : Enum<F>> sortList(
        name: String,
        fields: List<F>,
        max: Int,
        doc: String,
    ): ActionParam<List<SortTerm<F>>> = queryList(name, ParamType.sortOf(fields), doc).upTo(max)

    /** The body: one JSON value, of [type]. At most one; never on a `GET`. */
    protected fun <T> body(codec: JsonCodec<T>, type: KType, doc: String? = null): ActionBody<T> {
        check(body == null) { "$this has a body already" }
        return ActionBody(codec, type, doc).also { body = it }
    }

    /**
     * What the action reports while it runs: one JSON value of [type] per report. Declared by an action that is
     * [ApiAction.Reporting], of the same type; once.
     */
    protected fun <R> reports(codec: JsonCodec<R>, type: KType, doc: String? = null): ActionProgress<R> {
        check(progress == null) { "$this reports already" }
        return ActionProgress(codec, type, doc).also { progress = it }
    }

    private fun <P : ActionParam<*>> add(param: P): P {
        check(declared.none { it.name == param.name }) { "$this declares ${param.name} twice" }
        declared += param
        return param
    }

    /** The declared failure, or [Api.Error]'s, with [code]. */
    fun error(code: String): ApiError? = errors.firstOrNull { it.code == code } ?: Api.Error.entries.firstOrNull { it.code == code }

    /** The route's variables, in order. */
    val routeVariables: List<String> get() = VARIABLE.findAll(route).map { it.groupValues[1] }.toList()

    /**
     * Set once [validate] passed: a contract does not change, and is checked once. A plain field: a thread that does
     * not see it yet checks the contract again, which gives the same answer.
     */
    private var valid = false

    /**
     * Fails if the contract is not sound: the server checks each at start, a client before each call. Once it
     * passed, it returns at once.
     */
    fun validate() {
        if (valid) return
        require(ROUTE.matches(route)) { "$this: a route is /segment[/segment…], a segment of letters, digits, - and _, or {name}" }
        val pathNames = declared.filter { it.location == ParamLocation.PATH }.map { it.name }
        require(routeVariables.sorted() == pathNames.sorted()) {
            "$this: the route's variables ${routeVariables.sorted()} are not its path parameters ${pathNames.sorted()}"
        }
        require(method != HttpMethod.GET || body == null) { "$this: a GET has no body" }
        val codes = errors.map { it.code }
        require(codes.size == codes.toSet().size) { "$this declares the same error twice: $codes" }
        valid = true
    }

    override fun toString(): String = "$method $route"

    companion object {
        private val ROUTE = Regex("(/([A-Za-z0-9_-]+|\\{[A-Za-z][A-Za-z0-9]*\\}))+")
        private val VARIABLE = Regex("\\{([A-Za-z][A-Za-z0-9]*)\\}")
    }
}

/** The answer of an action: its codec, and its type for the API's description. */
class ActionAnswer<B>(val codec: JsonCodec<B>, val type: KType) {
    /** Bytes ([Codecs.BYTES]), not JSON. */
    val isBytes: Boolean get() = codec === Codecs.BYTES

    /** No body ([Codecs.VOID]): `204 No Content`. */
    val isNone: Boolean get() = codec === Codecs.VOID

    companion object {
        /** No body: the action answers `204`. */
        fun none(): ActionAnswer<Unit> = ActionAnswer(Codecs.VOID, typeOf<Unit>())
    }
}

/** The answer an action's [codec] writes and reads, of type [B]. */
inline fun <reified B> answer(codec: JsonCodec<B>): ActionAnswer<B> = ActionAnswer(codec, typeOf<B>())

/** The body of an action. */
class ActionBody<T>(val codec: JsonCodec<T>, val type: KType, val doc: String?)

/**
 * What an action reports while it runs ([ApiAction.Reporting]): one JSON value per report, written and read with its
 * [codec], which a task over REST carries (`{"task": "...", "progress": ...}`).
 *
 * @param R the type of a report
 */
class ActionProgress<R> internal constructor(
    val codec: JsonCodec<R>,
    /** The type of a report, for the API's description. */
    val type: KType,
    /** What it is, for the API's description; `null` for nothing said. */
    val doc: String?,
)

/** Where a parameter goes. */
enum class ParamLocation { PATH, QUERY }

/** A path or query parameter of an action. */
sealed class ActionParam<T>(val name: String, val location: ParamLocation, val type: ParamType<*>, val doc: String) {
    /** Whether a request must have it. */
    abstract val required: Boolean

    /** Whether it is sent once per value. */
    open val many: Boolean get() = false

    /** The least value it takes, for a number; `null` = any. A value under it is [Api.Error.INVALID_INPUT]. */
    var minimum: Number? = null
        private set

    /** The greatest value it takes, for a number; `null` = any. A value over it is [Api.Error.INVALID_INPUT]. */
    var maximum: Number? = null
        private set

    /**
     * Takes no number under [least]: the OpenAPI document says so, and a request with one is refused. Only for a
     * parameter of a number type (anything else is refused here). Read through [ActionContract.read]: an in-process
     * call that skips the codecs relies on the implementation's own checks.
     */
    fun atLeast(least: Number): ActionParam<T> = apply { requireNumber(); minimum = least }

    /** Takes no number over [most]: the OpenAPI document says so, and a request with one is refused. */
    fun atMost(most: Number): ActionParam<T> = apply { requireNumber(); maximum = most }

    /** The most values a list parameter takes; `null` = any. A request with more is [Api.Error.INVALID_INPUT]. */
    var maxItems: Int? = null
        private set

    /** Takes at most [count] values: the OpenAPI document says so (`maxItems`), and a request with more is refused. */
    fun upTo(count: Int): ActionParam<T> = apply {
        require(many) { "$name is no list: it takes no count" }
        require(count >= 1) { "$name takes at least one value: $count" }
        maxItems = count
    }

    private fun requireNumber() =
        require(type.schemaType == "integer" || type.schemaType == "number") { "$name is not a number: it takes no bounds" }

    /**
     * [value] read, refused when out of [minimum]..[maximum]. Compared as a `Double`: a bound past 2^53 is not exact,
     * and bounds are for counts and sizes, not for ids.
     */
    internal fun <V> bounded(value: V): V {
        val number = (value as? Number)?.toDouble() ?: return value
        minimum?.let { if (number < it.toDouble()) throw invalid("$name is at least $it: $value") }
        maximum?.let { if (number > it.toDouble()) throw invalid("$name is at most $it: $value") }
        return value
    }

    internal abstract fun write(request: ActionRequest, value: T)

    internal abstract fun read(request: ActionRequest): T

    internal class Single<T : Any>(name: String, location: ParamLocation, private val parse: ParamType<T>, doc: String, override val required: Boolean) :
        ActionParam<T>(name, location, parse, doc) {
        override fun write(request: ActionRequest, value: T) = request.put(this, parse.format(value))

        override fun read(request: ActionRequest): T = bounded(parse.parseOf(name, request.single(this) ?: throw invalid("$name is required")))
    }

    internal class Optional<T : Any>(name: String, private val parse: ParamType<T>, doc: String) :
        ActionParam<T?>(name, ParamLocation.QUERY, parse, doc) {
        override val required: Boolean get() = false

        override fun write(request: ActionRequest, value: T?) {
            if (value != null) request.put(this, parse.format(value))
        }

        override fun read(request: ActionRequest): T? = request.single(this)?.let { bounded(parse.parseOf(name, it)) }
    }

    internal class Many<T : Any>(name: String, private val parse: ParamType<T>, doc: String) :
        ActionParam<List<T>>(name, ParamLocation.QUERY, parse, doc) {
        override val required: Boolean get() = false
        override val many: Boolean get() = true

        override fun write(request: ActionRequest, value: List<T>) = value.forEach { request.put(this, parse.format(it)) }

        override fun read(request: ActionRequest): List<T> {
            val texts = request.all(this)
            maxItems?.let { if (texts.size > it) throw invalid("$name takes at most $it values: ${texts.size}") }
            return texts.map { bounded(parse.parseOf(name, it)) }
        }
    }
}

/**
 * The type of a parameter: how its value is written in a URL and read back. [schemaType], [schemaFormat],
 * [pattern] and [enumNames] are its OpenAPI type.
 */
class ParamType<T : Any>(
    val schemaType: String,
    val schemaFormat: String?,
    /** The regular expression a text of this type matches, for the OpenAPI document; `null` when any does. */
    val pattern: String?,
    private val formatter: (T) -> String,
    private val parser: (String) -> T?,
) {
    /** The names an enum takes ([enumOf]), for the OpenAPI document; empty for any other type. */
    var enumNames: List<String> = emptyList()
        private set

    /** A type with no [pattern]: any text its OpenAPI type allows. */
    constructor(schemaType: String, schemaFormat: String?, formatter: (T) -> String, parser: (String) -> T?) :
        this(schemaType, schemaFormat, null, formatter, parser)

    internal fun format(value: T): String = formatter(value)

    internal fun parseOf(name: String, text: String): T {
        val kind = enumNames.takeIf { it.isNotEmpty() }?.let { "one of ${it.joinToString(", ")}" }
            ?: pattern?.let { "a match of $it" } ?: schemaFormat ?: schemaType
        return parser(text) ?: throw invalid("$name is not $kind: '$text'")
    }

    companion object {
        val STRING = ParamType<String>("string", null, { it }, { it })
        // a number is read without the spaces around it (`?limit=%205`): they say nothing about the number
        val LONG = ParamType("integer", "int64", Long::toString) { it.trim().toLongOrNull() }
        val INT = ParamType("integer", "int32", Int::toString) { it.trim().toIntOrNull() }
        val DOUBLE = ParamType("number", "double", Double::toString) { it.trim().toDoubleOrNull() }
        val BOOLEAN = ParamType("boolean", null, Boolean::toString) { it.toBooleanStrictOrNull() }

        /** An item of an enum, by its name, of [items] (its `entries`): `ParamType.enumOf(Status.entries)`. */
        fun <E : Enum<E>> enumOf(items: List<E>): ParamType<E> {
            require(items.isNotEmpty()) { "an enum's parameter takes at least one item" }
            return ParamType<E>("string", null, { it.name }) { text -> text.trim().let { name -> items.firstOrNull { it.name == name } } }
                .apply { enumNames = items.map { it.name } }
        }

        /**
         * A term of a list's order over [fields], by name ([SortTerm.wire]): `NAME` or `NAME:asc` ascending,
         * `NAME:desc` descending. A list of them is [ActionContract.sortList].
         */
        fun <F : Enum<F>> sortOf(fields: List<F>): ParamType<SortTerm<F>> {
            require(fields.isNotEmpty()) { "an order takes at least one field" }
            val pattern = "^(" + fields.joinToString("|") { it.name } + ")(:(asc|desc))?$"
            // exactly what the pattern says: SortTerm.ofWire takes no spaces around the term
            return ParamType("string", null, pattern, SortTerm<F>::wire) { SortTerm.ofWire(it, fields) }
        }
    }
}

/**
 * The request of an action as it crosses the wire: the path variables, the query parameters and the body (JSON). The
 * contract writes an action into it, and reads one out of it; a value it cannot read is [Api.Error.INVALID_INPUT].
 */
class ActionRequest {
    private val pathValues = LinkedHashMap<String, String>()
    private val queryValues = ArrayList<Pair<String, String>>()

    /** The body as JSON, when there is one. */
    var bodyJson: String? = null

    /** The path variables, by name. */
    val path: Map<String, String> get() = pathValues

    /** The query parameters, in order; a name repeats for each value. */
    val query: List<Pair<String, String>> get() = queryValues

    operator fun <T> set(param: ActionParam<T>, value: T) = param.write(this, value)

    operator fun <T> get(param: ActionParam<T>): T = param.read(this)

    /** Writes the body. */
    fun <T> body(body: ActionBody<T>, value: T) {
        val out = JsonStreamWriter()
        body.codec.write(out, value)
        bodyJson = out.result()
    }

    /** Reads the body. */
    fun <T> body(body: ActionBody<T>): T {
        val json = bodyJson?.takeIf { it.isNotBlank() } ?: throw invalid("The request has no body")
        return try {
            body.codec.read(JsonStreamReader(json))
        } catch (e: ApiException) {
            throw e
        } catch (e: RuntimeException) {
            throw ApiException(Api.Error.INVALID_INPUT, "The body is not what the action takes: ${e.message}", cause = e)
        }
    }

    /** Sets a path variable, as the server read it from the URL. */
    fun pathValue(name: String, value: String) {
        pathValues[name] = value
    }

    /** Adds a query value, as the server read it from the URL. */
    fun queryValue(name: String, value: String) {
        queryValues += name to value
    }

    internal fun put(param: ActionParam<*>, value: String) {
        if (param.location == ParamLocation.PATH) pathValues[param.name] = value else queryValues += param.name to value
    }

    /** The one value of [param]; a query parameter of one value given more than once is refused, not guessed at. */
    internal fun single(param: ActionParam<*>): String? {
        if (param.location == ParamLocation.PATH) return pathValues[param.name]
        val values = all(param)
        if (values.size > 1) {
            throw ApiException(Api.Error.INVALID_INPUT, "${param.name} takes one value, and got ${values.size}")
        }
        return values.firstOrNull()
    }

    internal fun all(param: ActionParam<*>): List<String> = queryValues.filter { it.first == param.name }.map { it.second }

    /** [route] with its variables replaced and the query string after it, each value percent-encoded. */
    fun uri(route: String): String {
        val path = VARIABLE.replace(route) { match ->
            percentEncode(pathValues[match.groupValues[1]] ?: error("No value for {${match.groupValues[1]}}"))
        }
        if (queryValues.isEmpty()) return path
        return path + "?" + queryValues.joinToString("&") { (name, value) -> percentEncode(name) + "=" + percentEncode(value) }
    }

    private companion object {
        val VARIABLE = Regex("\\{([A-Za-z][A-Za-z0-9]*)\\}")
        const val UNRESERVED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
        val HEX = "0123456789ABCDEF".toCharArray()

        /** RFC 3986: anything but an unreserved character as `%XX` of its UTF-8 bytes. */
        fun percentEncode(text: String): String = buildString {
            for (byte in text.encodeToByteArray()) {
                val c = (byte.toInt() and 0xFF)
                if (c < 128 && c.toChar() in UNRESERVED) append(c.toChar()) else append('%').append(HEX[c shr 4]).append(HEX[c and 0x0F])
            }
        }
    }
}

internal fun invalid(message: String) = ApiException(Api.Error.INVALID_INPUT, message)
