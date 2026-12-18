package br.com.wdc.framework.rest.action

import br.com.wdc.framework.commons.serialization.JsonStreamWriter
import br.com.wdc.framework.domain.action.Action
import br.com.wdc.framework.domain.action.ActionInvoker
import br.com.wdc.framework.domain.action.ActionKind
import br.com.wdc.framework.domain.action.HttpActionRunner
import br.com.wdc.framework.rest.RawJson
import br.com.wdc.framework.rest.RestApi
import br.com.wdc.framework.rest.RestCall
import br.com.wdc.framework.rest.openapi.OperationDoc
import kotlin.reflect.javaType

/**
 * Serves [actions] over HTTP: one `POST <prefix><action.path>` each, with the request as the body and the response as
 * the answer, both through the action's codecs. What the action does is [invoker]'s, the same the server's own
 * presenters call, for the caller [caller] reads from the request (its authenticated principal, as the application
 * models its user).
 *
 * The route goes through the API's pipeline like any other: a [Action.public] action is a public route; the others
 * need the credential the API's security asks for. A [ActionKind.COMMAND] that is not public is a `transactional`
 * route: carried out once per call (`X-Request-Id`), in the request's transaction — give the invoker the same
 * `TransactionService` as the API's (`transactions { service }`), so its transaction joins that one. A public command
 * runs as it comes, in the invoker's transaction: the copies of a call are told apart by who sends them, and nobody
 * sends a public one — a stored answer (a sign-in's) would go to whoever repeats the call's ids.
 *
 * The OpenAPI description of each comes from the declaration: the summary, the request and response types, and the
 * declared errors, each status with its codes. A declared error is answered `{"error": <message>, "code": <code>}` (the
 * `code` is added to the API's `errorBody` when it is a map).
 *
 * Fails at once if [actions] is not exactly what [invoker] does ([ActionInvoker.requireExactly]).
 *
 * ```kotlin
 * val api = RestApi {
 *     security { … }
 *     actions(invoker, StoreActions.all, tags = listOf("Store")) { call -> call.principal?.let(::toUser) }
 * }
 * ```
 */
fun <P : Any> RestApi.Routes.actions(
    invoker: ActionInvoker<P>,
    actions: Collection<Action<*, *>>,
    prefix: String = HttpActionRunner.DEFAULT_BASE_PATH,
    tags: List<String> = emptyList(),
    caller: (RestCall) -> P?,
) {
    invoker.requireExactly(actions)
    group(prefix, tags = tags) {
        for (action in actions) {
            post(
                path = action.path,
                public = action.public,
                transactional = action.kind == ActionKind.COMMAND && !action.public,
                doc = { describe(action) },
            ) { call -> serve(action, invoker, call, caller) }
        }
    }
}

private suspend fun <P : Any, Q, R> serve(action: Action<Q, R>, invoker: ActionInvoker<P>, call: RestCall, caller: (RestCall) -> P?): RawJson {
    val request = call.readingBody { action.request.read(call.bodyInput()) }
    val response = invoker.invoke(action, request, caller(call))
    val out = JsonStreamWriter()
    action.response.write(out, response)
    return RawJson(out.result())
}

@OptIn(ExperimentalStdlibApi::class)
private fun OperationDoc.describe(action: Action<*, *>) {
    summary = action.summary
    operationId = action.path.trim('/').replace('/', '.')
    if (action.requestType.classifier != Unit::class) body(action.requestType.javaType)
    if (action.responseType.classifier == Unit::class) {
        response(200, EMPTY_OBJECT, description = "Done")
    } else {
        response(200, action.responseType.javaType)
    }
    response(400, ERROR_SCHEMA, description = errorsOf(action, 400, "Malformed request"))
    if (!action.public) response(401, ERROR_SCHEMA, description = "No signed-in caller")
    for (status in action.errors.map { it.status }.filter { it != 400 }.distinct()) {
        response(status, ERROR_SCHEMA, description = errorsOf(action, status, OperationDoc.defaultDescription(status)))
    }
}

/** The description of a status: what it means and the codes the action declares with it. */
private fun errorsOf(action: Action<*, *>, status: Int, meaning: String): String {
    val codes = action.errors.filter { it.status == status }.map { it.code }
    return if (codes.isEmpty()) meaning else "$meaning; `code`: ${codes.joinToString(", ") { "`$it`" }}"
}

/** What `ActionCodec.unit` writes: `{}`. */
private val EMPTY_OBJECT: Map<String, Any?> = mapOf("type" to "object")

private val ERROR_SCHEMA: Map<String, Any?> = mapOf(
    "type" to "object",
    "properties" to mapOf(
        "error" to mapOf("type" to "string", "description" to "What went wrong, for a log"),
        "code" to mapOf("type" to "string", "description" to "The declared failure, when it is one"),
    ),
)
