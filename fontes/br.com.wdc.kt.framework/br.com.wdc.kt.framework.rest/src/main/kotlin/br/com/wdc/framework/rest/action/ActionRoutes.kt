package br.com.wdc.framework.rest.action

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.HttpActionRunner
import br.com.wdc.framework.api.JsonCodec
import br.com.wdc.framework.api.ParamLocation
import br.com.wdc.framework.api.server.ApiInvoker
import br.com.wdc.framework.commons.concurrent.ProgressSink
import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.commons.serialization.JsonStreamWriter
import br.com.wdc.framework.rest.RawJson
import br.com.wdc.framework.rest.RestApi
import br.com.wdc.framework.rest.RestCall
import br.com.wdc.framework.rest.ServerTiming
import br.com.wdc.framework.rest.RestResponse
import br.com.wdc.framework.rest.openapi.OperationDoc
import br.com.wdc.framework.rest.security.ApiBearerAuthenticator
import br.com.wdc.framework.rest.security.ApiPrincipal
import br.com.wdc.framework.domain.security.SecurityContext
import kotlin.reflect.javaType

/**
 * Serves [contracts] over REST: each at its method and route under [prefix] (`GET /api/products/{productId}`), the
 * action built from the path, the query and the body through its contract, done by [invoker] — the same the server's
 * own presenters call —, for the user the request's token names and the client's address. The user is the API's
 * principal, which its authenticator, an [ApiBearerAuthenticator] of [invoker], told from the token through the
 * registry's `ApiAuthenticator`: the one place where a token becomes a caller, the runner in the process included. A
 * principal of another authenticator is the server's mistake.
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
 * - **An action that reports how far it got** ([br.com.wdc.framework.api.ApiAction.Reporting]), asked with
 *   [Api.PREFER_HEADER]: [Api.RESPOND_ASYNC] by a request that has an owner, is answered at once with a task, when
 *   [tasks] are given: `202`, `Location: <prefix>/tasks/<id>`, followed with `GET` and stopped with `DELETE` there, by
 *   its owner only ([ApiTasks]). The owner is the user the token names and the client's `X-Client-Id`, the user alone
 *   without the header, or, for a public action, whose call reads no token, the `X-Client-Id` alone; a look at the
 *   task reads it the same way. A token that no longer holds is `api.SESSION_EXPIRED` there, so the client renews it
 *   and asks again. A look at the caller's own task does not count in the per-minute limit; any other does. Without
 *   [tasks], or without the preference or an owner, the action answers when it is done.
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
fun RestApi.Routes.actions(
    invoker: ApiInvoker,
    contracts: Collection<ActionContract<*, *, *>>,
    prefix: String = HttpActionRunner.DEFAULT_BASE_PATH,
    tasks: ApiTasks? = null,
) {
    invoker.requireExactly(contracts)
    // every answer under the prefix has a code: a path no route has too
    answerUnmatchedUnder(prefix)
    val transactions = root.transactions
    group(prefix) {
        val following = tasks?.let { tasks ->
            val reporting = contracts.filter { it.progress != null }
            TaskFollowing(tasks, reporting, { call -> transactions.clientOf(call.request) })
                .also { it.register(this) }
        }
        for (contract in contracts.sortedBy { it.routeVariables.size }) {
            route(
                method = contract.method.name,
                path = contract.route,
                public = true,
                // the invoker opens the transaction, not the route
                transactional = false,
                doc = {
                    describe(
                        contract,
                        limited = root.securityConfig?.rateLimitOptions != null,
                        tasks = following != null,
                        measured = root.serverTimingOptions != null,
                    )
                },
            ) { call ->
                if (contract.method.isWrite && contract.keepsAnswer) {
                    call.once { serve(contract, invoker, call, following) }
                } else {
                    serve(contract, invoker, call, following)
                }
            }
                // a public action reads no token: it runs as anonymous whatever the call carries
                .anonymous = contract.public
        }
    }
}

private suspend fun serve(
    contract: ActionContract<*, *, *>,
    invoker: ApiInvoker,
    call: RestCall,
    following: TaskFollowing?,
): RestResponse {
    // the caller first: a call that may not run is refused before its request is read
    val who = callerOf(call)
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
    val address = call.http.ip()
    val reports = contract.progress
    if (following != null && reports != null && prefersTask(call)) {
        val owner = following.ownerOf(call, contract.public)
        if (owner != null) {
            // read now: the request is not there once the task runs
            return following.tasks.start(owner, contract.public, reports, following.location) { progress ->
                responseOf(contract, invoker.invoke(contract, action, who, address, told, progress), timing = null)
            }
        }
    }
    val answer = invoker.invoke(contract, action, who, address, told, ProgressSink.none())
    return responseOf(contract, answer, call.takeIf { it.request[ServerTiming.KEY] != null })
}

/**
 * The user the call's token names: the principal its [ApiBearerAuthenticator] told; `null` for none (no token, one
 * refused, or a public action's route, which reads none).
 */
private fun callerOf(call: RestCall): SecurityContext? = when (val principal = call.principal) {
    null -> null
    is ApiPrincipal -> principal.user
    else -> error(
        "The API's authenticator told a ${principal::class.simpleName}: the actions' routes take the ApiPrincipal of " +
            "an ApiBearerAuthenticator",
    )
}

/**
 * The answer of an action, as REST gives it. With the API's own Server-Timing on ([timing], the call it measures),
 * the action's time is one of its measurements, before `total`; otherwise the route writes the header itself.
 */
private fun responseOf(contract: ActionContract<*, *, *>, answer: ApiInvoker.Answer, timing: RestCall?): RestResponse {
    val headers = if (timing != null) {
        timing.timing("action", answer.time.inWholeNanoseconds)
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
            (contract.answer.codec as JsonCodec<Any?>).write(out, answer.body)
            RestResponse(200, RawJson(out.result()), headers)
        }
    }
}

/** Whether the call prefers a task ([Api.PREFER_HEADER]: [Api.RESPOND_ASYNC], among others; RFC 7240). */
private fun prefersTask(call: RestCall): Boolean {
    val prefer = call.header(Api.PREFER_HEADER) ?: return false
    return prefer.split(',').any { it.substringBefore(';').trim().equals(Api.RESPOND_ASYNC, ignoreCase = true) }
}

/**
 * The tasks' side of the actions' routes: where they are followed, and whose each one is ([ownerOf]).
 */
private class TaskFollowing(
    val tasks: ApiTasks,
    /** The actions that report how far they got, whose tasks the document describes. */
    private val reporting: List<ActionContract<*, *, *>>,
    /** The client's id a call carries (`X-Client-Id`), or `null`. */
    private val clientOf: (RestCall) -> String?,
) {
    /** Where the tasks are followed, the API's prefix included: set once the routes are registered. */
    var location: String = Api.TASKS_ROUTE
        private set

    /**
     * The owner of a task of an action, [public] or not, asked or looked at by [call]; `null` for a call that has
     * none. A public action's call reads no token: its owner is its client alone, whatever the call carries.
     */
    fun ownerOf(call: RestCall, public: Boolean): TaskOwner? {
        val client = clientOf(call)
        // a user without an id owns no task: the call's owner is its client alone, as for nobody
        val user = if (public) null else (call.request.principal as? ApiPrincipal)?.user?.userId?.toString()
        return if (user == null && client == null) null else TaskOwner(user, client)
    }

    fun register(routes: RestApi.Routes) {
        val timed = { routes.root.serverTimingOptions != null }
        val limited = { routes.root.securityConfig?.rateLimitOptions != null }
        val path = "${Api.TASKS_ROUTE}/{task}"
        val follow = routes.route("GET", path, public = true, doc = { describeFollow(timed(), limited()) }) { call ->
            val answer = tasks.follow(call.path("task")) { public -> lookerOf(call, public) }
            timedAsTheAction(call, answer ?: noSuchTask(call))
        }
        val stop = routes.route("DELETE", path, public = true, doc = { describeStop(timed(), limited()) }) { call ->
            tasks.stop(call.path("task")) { public -> lookerOf(call, public) } ?: noSuchTask(call)
        }
        // a look at the caller's own task does not count in its per-minute limit: a runner looks four times a second
        follow.counted = false
        stop.counted = false
        location = follow.path.removeSuffix("/{task}")
    }

    /** A look at a task that is not the caller's: it counts in the caller's limit, then finds nothing. */
    private fun noSuchTask(call: RestCall): Nothing {
        call.countInTheLimit()
        throw ApiException(Api.Error.NOT_FOUND)
    }

    /**
     * The answer of a task, with the action's time as the API's own Server-Timing has it, when it is on: one of its
     * measurements, before `total`, as an action answered at once has it.
     */
    private fun timedAsTheAction(call: RestCall, answer: RestResponse): RestResponse {
        if (call.request[ServerTiming.KEY] == null) return answer
        val time = ApiTiming.serverOf(answer.headers[Api.SERVER_TIMING_HEADER]) ?: return answer
        call.timing("action", time.inWholeNanoseconds)
        return RestResponse(answer.status, answer.body, answer.headers - Api.SERVER_TIMING_HEADER, answer.contentType)
    }

    /**
     * The owner of a look at a task of an action, [public] or not, read as the start read it. For an action that is
     * not public, a token that no longer holds is refused as expired, so the client renews it and asks again.
     */
    private fun lookerOf(call: RestCall, public: Boolean): TaskOwner? {
        if (!public && call.header("Authorization") != null && callerOf(call) == null) {
            throw ApiException(Api.Error.SESSION_EXPIRED)
        }
        return ownerOf(call, public)
    }

    private fun OperationDoc.describeFollow(timed: Boolean, limited: Boolean) {
        summary = "Follows a task"
        description = "While it runs, `202` with its last report. Once done, the answer of its action, success or " +
            "failure, as it would have come without `${Api.PREFER_HEADER}`, kept for " +
            "${ApiTasks.KEPT.inWholeMinutes} minutes"
        operationId = "TaskFollow"
        tags(TASKS_TAG)
        taskParameters()
        response(
            "202",
            mapOf(
                "description" to "Still running",
                "headers" to totalTiming(timed),
                "content" to mapOf(
                    "application/json" to mapOf(
                        "schema" to mapOf(
                            "oneOf" to reporting.map { mapOf("\$ref" to "#/components/schemas/${taskSchemaOf(it)}") },
                        ),
                    ),
                ),
            ),
        )
        // once done, what each action followed here answers: its success and its failures
        for (contract in reporting) {
            val own = OperationDoc().apply { describe(contract, limited, tasks = false, measured = timed) }
            for ((status, response) in own.responses) {
                // a copy of the request still being carried out is the request's answer, never the task's
                val inProgress = "`${Api.Error.IN_PROGRESS.code}`: ${Api.Error.IN_PROGRESS.message}"
                if ((response as? Map<*, *>)?.get("description") == inProgress) continue
                mergeResponse(status, response)
            }
            own.schemas.forEach { (name, schema) -> schemas.putIfAbsent(name, schema) }
        }
        taskFailures(limited)
    }

    private fun OperationDoc.describeStop(timed: Boolean, limited: Boolean) {
        summary = "Says a task is no longer wanted"
        description = "Its action is told it is no longer wanted, and may stop; a task already done is dropped"
        operationId = "TaskStop"
        tags(TASKS_TAG)
        taskParameters()
        response(204, null, description = "Done; no answer", headers = totalTiming(timed))
        taskFailures(limited)
    }

    private fun OperationDoc.taskParameters() {
        path("task", String::class.java, "The task's id, from the answer that started it")
        // the security of the actions followed here: a public action's task is its client's, with no token
        requiresAuthentication = reporting.any { !it.public }
    }

    private fun OperationDoc.taskFailures(limited: Boolean) {
        val failures = listOf(
            Api.Error.INVALID_INPUT to "an `${Api.CLIENT_ID_HEADER}` longer than ${Api.CLIENT_ID_MAX_LENGTH}",
            Api.Error.SESSION_EXPIRED to Api.Error.SESSION_EXPIRED.message,
            Api.Error.NOT_FOUND to "no such task of the caller's, or no longer kept",
        ) + if (limited) listOf(Api.Error.TOO_MANY_REQUESTS to "a look at what is not the caller's task, past the " +
            "per-minute limit (a look at its own does not count)") else emptyList()
        for ((error, text) in failures) {
            val doc = OperationDoc().apply { failure(error.status, "`${error.code}`: $text") }
            doc.schemas.forEach { (name, schema) -> schemas.putIfAbsent(name, schema) }
            mergeResponse(error.status.toString(), doc.responses.getValue(error.status.toString()))
        }
    }

    /** Adds [response] to [status]: a failure already there gets the other's description too. */
    private fun OperationDoc.mergeResponse(status: String, response: Any) {
        val current = responses[status]
        if (current is Map<*, *> && response is Map<*, *>) {
            val said = current["description"] as String
            val more = response["description"] as String
            if (more !in said) responses[status] = current + ("description" to "$said\n\n$more")
        } else if (current == null) {
            responses[status] = response
        }
    }
}

/** The API's own `Server-Timing` of an answer that carries out no action, when it is on ([timed]). */
private fun totalTiming(timed: Boolean): Map<String, Any?> = if (!timed) emptyMap() else mapOf(
    Api.SERVER_TIMING_HEADER to mapOf(
        "description" to "The time the server took to answer, in milliseconds: `total;dur=1.234`",
        "schema" to mapOf("type" to "string"),
    ),
)

/** The tag of the tasks' routes in the API's description. */
private const val TASKS_TAG = "task"

/** The name of the schema of [contract]'s task: `ProductImageUpdateTask`. */
private fun taskSchemaOf(contract: ActionContract<*, *, *>): String = operationIdOf(contract) + "Task"

@OptIn(ExperimentalStdlibApi::class)
private fun OperationDoc.describe(
    contract: ActionContract<*, *, *>,
    limited: Boolean,
    tasks: Boolean,
    measured: Boolean,
) {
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
            (param.maximum?.let { mapOf("maximum" to it) } ?: emptyMap()) +
            (param.type.pattern?.let { mapOf("pattern" to it) } ?: emptyMap())
        // a query parameter is optional unless it says otherwise, and a list is `form`, exploded (`?id=1&id=2`), unless
        // it says otherwise: the document says neither
        parameter(
            linkedMapOf<String, Any?>(
                "name" to param.name,
                "in" to if (param.location == ParamLocation.PATH) "path" else "query",
            ).apply {
                if (param.required) put("required", true)
                put("description", param.doc)
                put(
                    "schema",
                    if (!param.many) schema
                    else mapOf("type" to "array", "items" to schema) +
                        (param.maxItems?.let { mapOf("maxItems" to it) } ?: emptyMap()),
                )
            },
        )
    }
    val reports = contract.progress?.takeIf { tasks }
    if (reports != null) {
        parameter(
            linkedMapOf(
                "name" to Api.PREFER_HEADER,
                "in" to "header",
                "description" to "`${Api.RESPOND_ASYNC}` answers at once, `202`, with a task to follow at " +
                    "`Location`: its reports while it runs, then this answer",
                "schema" to mapOf("type" to "string", "enum" to listOf(Api.RESPOND_ASYNC)),
            ),
        )
    }
    contract.body?.let { body(it.type.javaType, description = it.doc) }
    val timed = mapOf(Api.SERVER_TIMING_HEADER to SERVER_TIMING)
    when {
        contract.answer.isNone -> response(204, null, description = "Done; no answer", headers = timed)
        contract.answer.isBytes -> response(200, mapOf("type" to "string", "format" to "binary"), "The bytes", "application/octet-stream", timed)
        else -> response(200, contract.answer.type.javaType, description = "The answer", headers = timed)
    }
    if (reports != null) {
        val name = taskSchemaOf(contract)
        val said = reports.doc?.takeIf { it.isNotBlank() }
        schema(
            name,
            mapOf(
                "type" to "object",
                "description" to "A task of ${operationIdOf(contract)}: its id, and its last report",
                "required" to listOf("task", "progress"),
                "properties" to mapOf(
                    "task" to mapOf("type" to "string", "description" to "The task's id"),
                    // the type of a report becomes its schema when the document is written
                    "progress" to mapOf(
                        "nullable" to true,
                        "description" to
                            (if (said == null) "The last report" else "$said: the last") + "; null for none yet",
                        "allOf" to listOf(reports.type.javaType),
                    ),
                ),
            ),
        )
        response(
            "202",
            mapOf(
                "description" to "Asked with `${Api.PREFER_HEADER}: ${Api.RESPOND_ASYNC}`: the task to follow",
                "headers" to mapOf(
                    "Location" to mapOf(
                        "description" to "Where the task is followed",
                        "schema" to mapOf("type" to "string"),
                    ),
                    "Preference-Applied" to mapOf(
                        "description" to "`${Api.RESPOND_ASYNC}`: the preference was applied",
                        "schema" to mapOf("type" to "string"),
                    ),
                ) + totalTiming(measured),
                "content" to mapOf(
                    "application/json" to mapOf("schema" to mapOf("\$ref" to "#/components/schemas/$name")),
                ),
            ),
        )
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
    if (limited || reports != null) addOnce(Api.Error.TOO_MANY_REQUESTS) // the per-minute limit, or too many tasks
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
