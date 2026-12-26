package br.com.wdc.framework.rest.action

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.HttpActionRunner
import br.com.wdc.framework.api.ParamLocation
import br.com.wdc.framework.api.server.ApiInvoker
import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.commons.serialization.JsonStreamWriter
import br.com.wdc.framework.rest.RawJson
import br.com.wdc.framework.rest.RestApi
import br.com.wdc.framework.rest.RestCall
import br.com.wdc.framework.rest.ServerTiming
import br.com.wdc.framework.rest.RestResponse
import br.com.wdc.framework.rest.openapi.OperationDoc
import kotlin.reflect.javaType

/**
 * Serves [contracts] over REST: each at its method and route under [prefix] (`GET /api/products/{productId}`), the
 * action built from the path, the query and the body through its contract, done by [invoker] — the same the server's
 * own presenters call —, for the caller [caller] reads from the request (its authenticated principal, as the
 * application models its user) and the client's address.
 *
 * - **The action decides who may call it, not the route.** Every route is public to the API's pipeline. A public
 *   action's reads no token: it runs as anonymous, whatever the call carries, so a database out of reach while a
 *   token would be resolved does not fail it. Another's reads the token when there is one, and the invoker answers it
 *   without a caller with `api.SESSION_EXPIRED` (401), so every failure of an action is its body
 *   `{"code", "message", "params"}`.
 * - **A write is carried out once per call** (`X-Request-Id`), a public one too: a copy from the same owner — the
 *   user and the client's `X-Client-Id`, or the `X-Client-Id` alone, never the address — gets the first one's answer.
 *   The route opens no transaction: the invoker opens the only one, so an implementation with `ownTransactions` runs in
 *   none over REST as well.
 * - **The answer** is the body as JSON, the bytes (`application/octet-stream`) when the answer is bytes, or `204`
 *   when there is none; with `Server-Timing: action;dur=…` and the headers the implementation added.
 * - **Fixed segments win**: the routes go in by how few variables they have, so `/products/prices` is matched before
 *   `/products/{productId}`.
 * - **No such route** under [prefix] ([RestApi.Routes.answerUnmatchedUnder]) is `api.NOT_FOUND`, and a route the API
 *   has there under another method is `api.METHOD_NOT_ALLOWED` (for `GET`, `POST`, `PUT`, `PATCH` and `DELETE`),
 *   whatever `handleUnmatched` says of the rest; a route registered later under the prefix is still reached.
 *
 * The OpenAPI description of each comes from its contract: the subject as its tag, the summary, the parameters with
 * their bounds, the body, the answer with its `Server-Timing`, the security when it needs a session, and exactly the
 * failures it may answer, grouped by status, each with the body `ApiErrorBody` every failure has: those it declares (an
 * implementation answers `api.FORBIDDEN`, `api.NOT_FOUND` and `api.TOO_MANY_REQUESTS` only when declared:
 * [Api.Error.declaredByTheAction]), and those the framework answers by itself — `api.INVALID_INPUT` when it takes a
 * request, `api.SESSION_EXPIRED` when it is not public, `api.IN_PROGRESS` on a write that keeps its answer (a copy
 * still being carried out), `api.TOO_MANY_REQUESTS` when the API limits each caller per minute, `api.UNAVAILABLE` and
 * `api.INTERNAL`.
 *
 * Fails at once if [contracts] is not exactly what [invoker] does, or one is not sound.
 */
fun <P : Any> RestApi.Routes.actions(
    invoker: ApiInvoker<P>,
    contracts: Collection<ActionContract<*, *, *>>,
    prefix: String = HttpActionRunner.DEFAULT_BASE_PATH,
    caller: (RestCall) -> P?,
) {
    invoker.requireExactly(contracts)
    // every answer under the prefix has a code: a path no route has too
    answerUnmatchedUnder(prefix)
    group(prefix) {
        for (contract in contracts.sortedBy { it.routeVariables.size }) {
            route(
                method = contract.method.name,
                path = contract.route,
                public = true,
                // the invoker opens the transaction, not the route
                transactional = false,
                doc = { describe(contract, limited = root.securityConfig?.rateLimitOptions != null) },
            ) { call -> if (contract.method.isWrite && contract.keepsAnswer) call.once { serve(contract, invoker, call, caller) } else serve(contract, invoker, call, caller) }
                // a public action reads no token: it runs as anonymous whatever the call carries
                .anonymous = contract.public
        }
    }
}

private suspend fun <P : Any> serve(contract: ActionContract<*, *, *>, invoker: ApiInvoker<P>, call: RestCall, caller: (RestCall) -> P?): RestResponse {
    // the caller first: a call that may not run is refused before its request is read
    val who = caller(call)
    if (!contract.public && who == null) {
        throw br.com.wdc.framework.api.ApiException(Api.Error.SESSION_EXPIRED)
    }
    val request = ActionRequest()
    contract.routeVariables.forEach { name -> request.pathValue(name, call.path(name)) }
    contract.params.filter { it.location == ParamLocation.QUERY }.forEach { param ->
        call.queries(param.name).forEach { request.queryValue(param.name, it) }
    }
    if (contract.body != null) request.bodyJson = call.bodyText()
    val action = contract.read(request)
    // the language and time zone the client told: what the action shows, never what it may do
    val told = ClientLocale(call.header("Accept-Language"), call.header(Api.TIME_ZONE_HEADER))
    val answer = invoker.invoke(contract, action, who, call.http.ip(), told)
    // with the API's own Server-Timing on, the action's time is one of its measurements, before `total`; otherwise
    // the route writes the header itself
    val headers = if (call.request[ServerTiming.KEY] != null) {
        call.timing("action", answer.time.inWholeNanoseconds)
        answer.headers
    } else {
        answer.headers + (Api.SERVER_TIMING_HEADER to ApiTiming.serverTimingOf(answer.time))
    }
    return when {
        contract.answer.isNone || answer.body == null -> RestResponse(204, null, headers)
        contract.answer.isBytes -> RestResponse(200, answer.body, headers, contentType = "application/octet-stream")
        else -> {
            val out = JsonStreamWriter()
            @Suppress("UNCHECKED_CAST")
            (contract.answer.codec as br.com.wdc.framework.api.JsonCodec<Any?>).write(out, answer.body)
            RestResponse(200, RawJson(out.result()), headers)
        }
    }
}

@OptIn(ExperimentalStdlibApi::class)
private fun OperationDoc.describe(contract: ActionContract<*, *, *>, limited: Boolean) {
    summary = contract.summary
    description = contract.description
    operationId = operationIdOf(contract)
    tags(contract.subject)
    // public to the pipeline, the route refuses an anonymous call to an action that is not public
    requiresAuthentication = !contract.public
    for (param in contract.params) {
        val schema: Map<String, Any?> = mapOf("type" to param.type.schemaType) +
            (param.type.schemaFormat?.let { mapOf("format" to it) } ?: emptyMap()) +
            (param.minimum?.let { mapOf("minimum" to it) } ?: emptyMap()) +
            (param.maximum?.let { mapOf("maximum" to it) } ?: emptyMap())
        // a query parameter is optional unless it says otherwise, and a list is `form`, exploded (`?id=1&id=2`), unless
        // it says otherwise: the document says neither
        parameter(
            linkedMapOf<String, Any?>(
                "name" to param.name,
                "in" to if (param.location == ParamLocation.PATH) "path" else "query",
            ).apply {
                if (param.required) put("required", true)
                put("description", param.doc)
                put("schema", if (param.many) mapOf("type" to "array", "items" to schema) else schema)
            },
        )
    }
    contract.body?.let { body(it.type.javaType, description = it.doc) }
    val timed = mapOf(Api.SERVER_TIMING_HEADER to SERVER_TIMING)
    when {
        contract.answer.isNone -> response(204, null, description = "Done; no answer", headers = timed)
        contract.answer.isBytes -> response(200, mapOf("type" to "string", "format" to "binary"), "The bytes", "application/octet-stream", timed)
        else -> response(200, contract.answer.type.javaType, description = "The answer", headers = timed)
    }
    // exactly the failures it may answer, by status, each with the body every failure has: what it declares (an
    // action that counts its calls declares `api.TOO_MANY_REQUESTS`), a refused request only when it takes one, no
    // session only when it needs one, a copy still being carried out on a write that keeps its answer, the API's
    // per-minute limit when it has one, and the two any call may meet
    val failures = contract.errors.toMutableList<br.com.wdc.framework.api.ApiError>()
    fun addOnce(error: Api.Error) {
        if (error !in failures) failures += error
    }
    if (contract.params.isNotEmpty() || contract.body != null) addOnce(Api.Error.INVALID_INPUT)
    if (!contract.public) addOnce(Api.Error.SESSION_EXPIRED)
    if (contract.method.isWrite && contract.keepsAnswer) addOnce(Api.Error.IN_PROGRESS)
    if (limited) addOnce(Api.Error.TOO_MANY_REQUESTS) // the per-minute limit
    addOnce(Api.Error.UNAVAILABLE)
    addOnce(Api.Error.INTERNAL)
    for ((status, errors) in failures.groupBy { it.status }.toSortedMap()) {
        failure(status, errors.joinToString("\n\n") { "`${it.code}`: ${it.message}" })
    }
}

/** The action's class name (`ProductQuery`): the contract is its companion object. */
private fun operationIdOf(contract: ActionContract<*, *, *>): String =
    contract::class.java.enclosingClass?.simpleName ?: contract::class.java.simpleName

private val SERVER_TIMING: Map<String, Any?> = mapOf(
    "description" to "The time the server took to carry the action out, in milliseconds: `action;dur=12.345`",
    "schema" to mapOf("type" to "string"),
)
