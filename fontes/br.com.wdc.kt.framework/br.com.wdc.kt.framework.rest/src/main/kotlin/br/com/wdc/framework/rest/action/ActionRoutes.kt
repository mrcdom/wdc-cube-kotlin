package br.com.wdc.framework.rest.action

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.HttpActionRunner
import br.com.wdc.framework.api.ParamLocation
import br.com.wdc.framework.api.server.ApiInvoker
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
 * - **The action decides who may call it, not the route.** Every route is public to the API's pipeline, which still
 *   reads the token when there is one; the invoker answers an action that is not public without a caller with
 *   `api.SESSION_EXPIRED` (401), so every failure of an action is its body `{"code", "message", "params"}`.
 * - **A write is carried out once per call** (`X-Request-Id`), in the request's transaction: the route is
 *   `transactional` — but not a public one, which runs as it comes, in the invoker's transaction. Give the invoker the same `TransactionService` as the API's, so its transaction joins that one.
 * - **The answer** is the body as JSON, the bytes (`application/octet-stream`) when the answer is bytes, or `204`
 *   when there is none; with `Server-Timing: action;dur=…` and the headers the implementation added.
 * - **Fixed segments win**: the routes go in by how few variables they have, so `/products/prices` is matched before
 *   `/products/{productId}`.
 *
 * The OpenAPI description of each comes from its contract: the subject as its tag, the summary, the parameters, the
 * body and the answer, and the failures it declares grouped by status, with those of [Api.Error] it may answer.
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
    group(prefix) {
        for (contract in contracts.sortedBy { it.routeVariables.size }) {
            route(
                method = contract.method.name,
                path = contract.route,
                public = true,
                // a public write runs as it comes, in the invoker's transaction: nobody tells its copies apart, and a
                // stored answer (a sign-in's) would go to whoever repeats the call's ids
                transactional = contract.method.writes && !contract.public,
                doc = { describe(contract) },
            ) { call -> serve(contract, invoker, call, caller) }
        }
    }
}

private suspend fun <P : Any> serve(contract: ActionContract<*, *, *>, invoker: ApiInvoker<P>, call: RestCall, caller: (RestCall) -> P?): RestResponse {
    // the caller first: a call that may not run is refused before its request is read
    val who = caller(call)
    if (!contract.public && who == null) {
        throw br.com.wdc.framework.api.ApiException(Api.Error.SESSION_EXPIRED, "$contract needs a signed-in user")
    }
    val request = ActionRequest()
    contract.routeVariables.forEach { name -> request.pathValue(name, call.path(name)) }
    contract.params.filter { it.location == ParamLocation.QUERY }.forEach { param ->
        call.queries(param.name).forEach { request.queryValue(param.name, it) }
    }
    if (contract.body != null) request.bodyJson = call.bodyText()
    val action = contract.read(request)
    val answer = invoker.invoke(contract, action, who, call.http.ip())
    // with the API's own Server-Timing on, the action's time is one of its measurements, before `total`; otherwise
    // the route writes the header itself
    val headers = if (call.request[ServerTiming.KEY] != null) {
        call.timing("action", answer.time.inWholeNanoseconds)
        answer.headers
    } else {
        answer.headers + (Api.SERVER_TIMING_HEADER to ApiTiming.serverTimingOf(answer.time))
    }
    return when {
        contract.answer.void || answer.body == null -> RestResponse(204, null, headers)
        contract.answer.bytes -> RestResponse(200, answer.body, headers, contentType = "application/octet-stream")
        else -> {
            val out = JsonStreamWriter()
            @Suppress("UNCHECKED_CAST")
            (contract.answer.codec as br.com.wdc.framework.api.JsonCodec<Any?>).write(out, answer.body)
            RestResponse(200, RawJson(out.result()), headers)
        }
    }
}

@OptIn(ExperimentalStdlibApi::class)
private fun OperationDoc.describe(contract: ActionContract<*, *, *>) {
    summary = contract.summary
    description = contract.description
    operationId = operationIdOf(contract)
    tags(contract.subject)
    // public to the pipeline, the route refuses an anonymous call to an action that is not public
    requiresAuthentication = !contract.public
    for (param in contract.params) {
        val schema: Map<String, Any?> = mapOf("type" to param.type.schemaType) + (param.type.schemaFormat?.let { mapOf("format" to it) } ?: emptyMap())
        parameter(
            mapOf(
                "name" to param.name,
                "in" to if (param.location == ParamLocation.PATH) "path" else "query",
                "required" to param.required,
                "description" to param.doc,
                "schema" to if (param.many) mapOf("type" to "array", "items" to schema) else schema,
            ) + (if (param.many) mapOf("style" to "form", "explode" to true) else emptyMap()),
        )
    }
    contract.body?.let { body(it.type.javaType) }
    when {
        contract.answer.void -> response(204, null, description = "Done")
        contract.answer.bytes -> response(200, mapOf("type" to "string", "format" to "binary"), contentType = "application/octet-stream")
        else -> response(200, contract.answer.type.javaType)
    }
    val failures = contract.errors.toMutableList<br.com.wdc.framework.api.ApiError>()
    failures += Api.Error.INVALID_INPUT
    if (!contract.public) failures += Api.Error.SESSION_EXPIRED
    failures += Api.Error.TOO_MANY_REQUESTS
    failures += Api.Error.UNAVAILABLE
    failures += Api.Error.INTERNAL
    for ((status, errors) in failures.groupBy { it.status }.toSortedMap()) {
        response(status, ERROR_SCHEMA, description = errors.joinToString("; ") { "`${it.code}`: ${it.message}" })
    }
}

/** The action's class name (`ProductQuery`): the contract is its companion object. */
private fun operationIdOf(contract: ActionContract<*, *, *>): String =
    contract::class.java.enclosingClass?.simpleName ?: contract::class.java.simpleName

private val ERROR_SCHEMA: Map<String, Any?> = mapOf(
    "type" to "object",
    "required" to listOf("code"),
    "properties" to mapOf(
        "code" to mapOf("type" to "string", "description" to "The failure: its subject and its name, `purchase.INVALID_ITEM`"),
        "message" to mapOf("type" to "string", "description" to "What went wrong, for a log"),
        "params" to mapOf(
            "type" to "object",
            "additionalProperties" to mapOf("type" to "string"),
            "description" to "Values the message may use (`seconds` to wait, on a 429)",
        ),
    ),
)
