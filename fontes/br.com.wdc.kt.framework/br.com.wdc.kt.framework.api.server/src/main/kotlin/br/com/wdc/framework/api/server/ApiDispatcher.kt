package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.ActionContract
import br.com.wdc.framework.api.ActionRequest
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiErrorBody
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.JsonCodec
import br.com.wdc.framework.api.ParamLocation
import br.com.wdc.framework.commons.concurrent.ProgressSink
import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.commons.serialization.JsonStreamWriter
import br.com.wdc.framework.domain.security.SecurityContext
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.coroutines.cancellation.CancellationException

/**
 * Answers the requests to the actions, with no web server of its own: the web server hands it each request under the
 * API's base (`/api`) and sends what it gives back, as it is (`JavalinApiRoutes`, in `framework-rest`, does it for
 * Javalin). It has no rule of the application.
 *
 * - **The route.** Each of [contracts] answers at its method and route; of two routes that match, the one with fewer
 *   variable segments (`/products/prices` before `/products/{productId}`). A path no action has is
 *   `api.NOT_FOUND`, and one an action has under another method `api.METHOD_NOT_ALLOWED`, with the methods the path
 *   has in `Allow`.
 * - **The action decides who may call it.** A public action reads no token: it runs as anonymous, whatever the call
 *   carries, so a database out of reach while a token would be resolved does not fail it. Another's reads the token of
 *   `Authorization: Bearer`, when there is one, and the invoker's registry tells its user ([ApiInvoker.callerOf]):
 *   without one, the action is `api.SESSION_EXPIRED` (401).
 * - **A write is carried out once per call** ([Api.REQUEST_ID_HEADER], at most [Api.CLIENT_ID_MAX_LENGTH]
 *   characters), a public one too: a copy from the same owner — the user and the client's [Api.CLIENT_ID_HEADER], or
 *   the client's id alone, never the address — gets the first one's answer; without a user, the body is part of the
 *   call, so the answer kept goes back only to a copy of the same request. A write that names no id or no owner, and
 *   one whose contract keeps no answer ([ActionContract.keepsAnswer], one that gives credentials), is carried out
 *   each time. A copy that comes while the first still runs waits for it, and is `api.IN_PROGRESS` past the wait.
 * - **The answer** is the body as JSON, the bytes (`application/octet-stream`) when the answer is bytes, or `204`
 *   when there is none; with `Server-Timing: action;dur=…`, the headers the implementation added, and
 *   `Cache-Control: no-store` unless the implementation said how it may be kept.
 * - **A failure** goes as its status and [ApiErrorBody] (`{"code", "message", "params"}`), with `Retry-After` on a
 *   429 that says its `seconds`, and `Cache-Control: no-store`; one that is not an [ApiException] is translated as an
 *   action's failure is (the data out of reach `api.UNAVAILABLE`, anything else `api.INTERNAL`).
 * - **An action that reports how far it got** ([br.com.wdc.framework.api.ApiAction.Reporting]), asked with
 *   [Api.PREFER_HEADER]: [Api.RESPOND_ASYNC] by a request that has an owner, is answered at once with a task, when
 *   [tasks] are given: `202`, `Location: /tasks/<id>` (under the API's base), followed with `GET` and stopped with
 *   `DELETE` there, by its owner only ([ApiTasks]). The owner is the user the token names and the client's id, the
 *   user alone without the header, or, for a public action, whose call reads no token, the client's id alone; a look
 *   at the task reads it the same way. A token that no longer holds is `api.SESSION_EXPIRED` there, so the client
 *   renews it and asks again. Without [tasks], or without the preference or an owner, the action answers when it is
 *   done.
 *
 * The registry must have started ([ApiRegistry.requireExactly]): it answers the registry's contracts, done by its
 * invoker ([ApiRegistry.invoker]).
 */
class ApiDispatcher internal constructor(
    registry: ApiRegistry,
    private val idempotent: IdempotentWrites,
    private val tasks: ApiTasks?,
) {

    /**
     * A dispatcher of [registry]'s actions, a registry that has started ([ApiRegistry.requireExactly]). With [tasks],
     * where an action that reports runs when the request prefers a task ([Api.PREFER_HEADER]: [Api.RESPOND_ASYNC]),
     * and where its client follows it ([Api.TASKS_ROUTE]); without, an action that reports how far it got answers
     * when it is done, whatever the request prefers.
     */
    constructor(registry: ApiRegistry, tasks: ApiTasks? = null) : this(registry, IdempotentWrites(), tasks)

    /** A contract with its route, read once. */
    private class Route(val contract: ActionContract<*, *, *>, val pattern: RoutePattern)

    private val invoker: ApiInvoker = registry.invoker()

    private val routes: List<Route> = registry.contracts.map { Route(it, RoutePattern(it.route)) }

    /** The contracts it answers, in the order they were registered (for the web server's routes and the API's document). */
    val contracts: List<ActionContract<*, *, *>> get() = routes.map { it.contract }

    /** Whether it follows the tasks of the actions that report ([ApiTasks]). */
    val followsTasks: Boolean get() = tasks != null

    /** Answers one request. It never throws, but for the cancellation of the coroutine it runs in. */
    suspend fun dispatch(request: ApiRequest): ApiResponse = try {
        route(request)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        failureOf(e as? ApiException ?: invoker.translated("${request.method} ${request.path}", e))
    }

    private suspend fun route(request: ApiRequest): ApiResponse {
        val path = request.path.ifEmpty { "/" }
        if (tasks != null && path.startsWith(Api.TASKS_ROUTE + "/")) {
            return followTask(request, tasks, path.removePrefix(Api.TASKS_ROUTE + "/").trimEnd('/'))
        }
        var found: Route? = null
        var variables: Map<String, String> = emptyMap()
        val allowed = sortedSetOf<String>()
        for (route in routes) {
            val values = route.pattern.match(path) ?: continue
            allowed += route.contract.method.name
            if (route.contract.method.name.equals(request.method, ignoreCase = true) &&
                (found == null || route.pattern.variables < found.pattern.variables)
            ) {
                found = route
                variables = values
            }
        }
        if (found == null) {
            // the methods the path has, as HTTP asks of a 405
            if (allowed.isNotEmpty()) return methodNotAllowed(allowed)
            throw ApiException(Api.Error.NOT_FOUND)
        }
        val contract = found.contract
        // a public action reads no token: it runs as anonymous, whatever the call carries
        val caller = if (contract.public) null else invoker.callerOf(tokenOf(request))
        return if (contract.method.isWrite && contract.keepsAnswer) {
            once(request, path, caller) { serve(contract, variables, request, caller) }
        } else {
            serve(contract, variables, request, caller)
        }
    }

    /**
     * Carries [write] out once per call ([IdempotentWrites]): the request's id, refused when too long whoever sends it,
     * and its owner ([ownerOf]); a call with neither runs as it comes.
     */
    private suspend fun once(
        request: ApiRequest,
        path: String,
        caller: SecurityContext?,
        write: suspend () -> ApiResponse,
    ): ApiResponse {
        // a call that names no id runs as it comes, and its client's id is not read
        val requestId = request.header(Api.REQUEST_ID_HEADER)?.trim()
        if (requestId.isNullOrEmpty()) return write()
        if (requestId.length > Api.CLIENT_ID_MAX_LENGTH) {
            throw invalid("${Api.REQUEST_ID_HEADER} is longer than ${Api.CLIENT_ID_MAX_LENGTH}")
        }
        val owner = ownerOf(caller, request) ?: return write()
        var call = request.method.uppercase() + " " + path + queryText(request.query)
        if (caller?.userId == null) {
            // the owner is then only what the client says it is: the answer kept goes back only to a copy of the same
            // request, never to another client that chose the same ids
            call += "\nbody:" + IdempotentWrites.sha256(request.body)
        }
        return idempotent.run(owner, requestId, call, write)
    }

    /** The action of the request, carried out: at once as a task, when it may be one, or when it is done. */
    private suspend fun serve(
        contract: ActionContract<*, *, *>,
        variables: Map<String, String>,
        request: ApiRequest,
        caller: SecurityContext?,
    ): ApiResponse {
        // the caller first: a call that may not run is refused before its request is read
        if (!contract.public && caller == null) throw ApiException(Api.Error.SESSION_EXPIRED)
        val received = ActionRequest()
        for (name in contract.routeVariables) received.pathValue(name, decoded(name, variables.getValue(name)))
        for (param in contract.params) {
            if (param.location != ParamLocation.QUERY) continue
            request.query[param.name]?.forEach { received.queryValue(param.name, it) }
        }
        if (contract.body != null) received.bodyJson = request.body.decodeToString()
        val action = contract.read(received)
        // the language and time zone the client told: what the action shows, never what it may do; read now, as the
        // address, since the request is not there once a task runs
        val told = ClientLocale(request.header("Accept-Language"), request.header(Api.TIME_ZONE_HEADER))
        val address = request.clientAddress
        val reports = contract.progress
        if (tasks != null && reports != null && prefersTask(request)) {
            val owner = taskOwnerOf(caller, request, contract.public)
            if (owner != null) {
                return tasks.start(owner, contract.public, reports) { progress ->
                    answerOf(contract, invoker.invoke(contract, action, caller, address, told, progress))
                }
            }
        }
        return answerOf(contract, invoker.invoke(contract, action, caller, address, told, ProgressSink.none()))
    }

    /** `GET` or `DELETE` of `/tasks/<id>`, by its owner only. */
    private fun followTask(request: ApiRequest, tasks: ApiTasks, id: String): ApiResponse {
        if (id.isEmpty() || '/' in id) throw ApiException(Api.Error.NOT_FOUND)
        val method = request.method.uppercase()
        if (method != "GET" && method != "DELETE") return methodNotAllowed(sortedSetOf("DELETE", "GET"))
        val ownerOf = { public: Boolean -> lookerOf(request, public) }
        val answer = if (method == "GET") tasks.follow(id, ownerOf) else tasks.stop(id, ownerOf)
        return answer ?: throw ApiException(Api.Error.NOT_FOUND)
    }

    /**
     * The owner of a look at a task of an action, [public] or not, read as the start read it. A public action's task
     * is its client's, whatever token comes. For another, a token that no longer holds is refused as expired, so the
     * client renews it and asks again.
     */
    private fun lookerOf(request: ApiRequest, public: Boolean): TaskOwner? {
        if (public) return taskOwnerOf(null, request, public = true)
        val caller = invoker.callerOf(tokenOf(request))
        if (caller == null && request.header("Authorization") != null) throw ApiException(Api.Error.SESSION_EXPIRED)
        return taskOwnerOf(caller, request, public = false)
    }

    /**
     * The owner of a task of an action, [public] or not; `null` for a call that has none. A user without an id owns no
     * task: the call's owner is then its client alone, as for nobody.
     */
    private fun taskOwnerOf(caller: SecurityContext?, request: ApiRequest, public: Boolean): TaskOwner? {
        val client = clientOf(request)
        val user = if (public) null else caller?.userId?.toString()
        return if (user == null && client == null) null else TaskOwner(user, client)
    }

    /**
     * Whose kept answers a write goes with: the user's and the client's, signed in (`user:<id>/client:<id>`, or
     * `user:<id>` when the client does not name itself); else the client's that names itself (`client:<id>`); `null`
     * for neither. Never the address: clients behind one share it.
     */
    private fun ownerOf(caller: SecurityContext?, request: ApiRequest): String? {
        val client = clientOf(request)?.let { "client:$it" }
        val user = caller?.userId ?: return client
        return "user:$user" + (client?.let { "/$it" } ?: "")
    }

    /** The client's id ([Api.CLIENT_ID_HEADER]), or `null`; one longer than [Api.CLIENT_ID_MAX_LENGTH] is refused. */
    private fun clientOf(request: ApiRequest): String? {
        val client = request.header(Api.CLIENT_ID_HEADER)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (client.length > Api.CLIENT_ID_MAX_LENGTH) {
            throw invalid("${Api.CLIENT_ID_HEADER} is longer than ${Api.CLIENT_ID_MAX_LENGTH}")
        }
        return client
    }

    /** The answer of an action, as it goes back: JSON, the bytes, or nothing (`204`). */
    private fun answerOf(contract: ActionContract<*, *, *>, answer: ApiInvoker.Answer): ApiResponse {
        val headers = LinkedHashMap(answer.headers)
        if (headers.keys.none { it.equals(CACHE_CONTROL, ignoreCase = true) }) headers[CACHE_CONTROL] = NO_STORE
        headers[Api.SERVER_TIMING_HEADER] = ApiTiming.serverTimingOf(answer.time)
        val body = answer.body
        return when {
            contract.answer.isNone || body == null -> ApiResponse(204, null, ByteArray(0), headers)
            contract.answer.isBytes -> ApiResponse(200, "application/octet-stream", body as ByteArray, headers)
            else -> {
                val out = JsonStreamWriter()
                @Suppress("UNCHECKED_CAST")
                (contract.answer.codec as JsonCodec<Any?>).write(out, body)
                ApiResponse(200, JSON, out.result().toByteArray(Charsets.UTF_8), headers)
            }
        }
    }

    companion object {
        private const val JSON = "application/json"
        private const val CACHE_CONTROL = "Cache-Control"
        private const val NO_STORE = "no-store"
        private const val BEARER = "Bearer "

        /**
         * [failure] as the API answers it: [status] (its error's, unless told another, as a 413 of the web server's)
         * with its [ApiErrorBody], `Cache-Control: no-store`, and `Retry-After` on a 429 that says its `seconds`.
         */
        fun failureOf(failure: ApiException, status: Int = failure.error.status): ApiResponse {
            val out = JsonStreamWriter()
            ApiErrorBody.write(out, ApiErrorBody.of(failure))
            val headers = linkedMapOf(CACHE_CONTROL to NO_STORE)
            val seconds = failure.params["seconds"]
            if (failure.error.status == 429 && seconds != null) headers["Retry-After"] = seconds
            return ApiResponse(status, JSON, out.result().toByteArray(Charsets.UTF_8), headers)
        }

        private fun methodNotAllowed(allowed: Set<String>): ApiResponse =
            failureOf(ApiException(Api.Error.METHOD_NOT_ALLOWED)).withHeader("Allow", allowed.joinToString(", "))

        /**
         * The token of `Authorization: Bearer <token>`, the scheme in any case (RFC 9110); `null` without one, or with
         * another scheme.
         */
        private fun tokenOf(request: ApiRequest): String? {
            val value = request.header("Authorization")?.trim() ?: return null
            if (!value.regionMatches(0, BEARER, 0, BEARER.length, ignoreCase = true)) return null
            return value.substring(BEARER.length).trim().ifEmpty { null }
        }

        /** Whether the request prefers a task ([Api.PREFER_HEADER]: [Api.RESPOND_ASYNC], among others; RFC 7240). */
        private fun prefersTask(request: ApiRequest): Boolean {
            val prefer = request.header(Api.PREFER_HEADER) ?: return false
            return prefer.split(',').any { it.substringBefore(';').trim().equals(Api.RESPOND_ASYNC, ignoreCase = true) }
        }

        /** A segment of the path, its percent escapes decoded; a `+` stays a `+`, as in any path. */
        private fun decoded(name: String, segment: String): String = try {
            URLDecoder.decode(segment.replace("+", "%2B"), Charsets.UTF_8)
        } catch (_: IllegalArgumentException) {
            throw invalid("$name is not well encoded")
        }

        /**
         * The query as one call names it: its names sorted, each name's values in the order they came, so that a
         * client that writes `?a=1&b=2` and one that writes `?b=2&a=1` make the same call. Each name and value is
         * encoded again from its decoded text, so `?a=%41` and `?a=A` are one call, and `?a=1%26b=2` (one name) is
         * not `?a=1&b=2` (two).
         */
        private fun queryText(query: Map<String, List<String>>): String =
            query.entries.sortedBy { it.key }
                .flatMap { (name, values) -> values.map { encoded(name) + "=" + encoded(it) } }
                .joinToString("&", prefix = "?")
                .takeIf { it.length > 1 } ?: ""

        private fun encoded(text: String): String = URLEncoder.encode(text, Charsets.UTF_8)

        private fun invalid(why: String) = ApiException(Api.Error.INVALID_INPUT, why)
    }
}
