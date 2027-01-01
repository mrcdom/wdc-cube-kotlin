package br.com.wdc.framework.rest

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.HttpActionRunner
import br.com.wdc.framework.api.server.ApiDispatcher
import br.com.wdc.framework.api.server.ApiRegistry
import br.com.wdc.framework.api.server.ApiRequest
import br.com.wdc.framework.api.server.ApiResponse
import br.com.wdc.framework.commons.log.Log
import io.javalin.config.JavalinConfig
import io.javalin.http.Context
import io.javalin.http.HandlerType
import io.javalin.http.HttpResponseException
import java.util.Locale
import kotlinx.coroutines.runBlocking

/**
 * Publishes the actions of an [ApiRegistry] on a Javalin, at `<prefix>/api` (`/api`, or `/<context>/api`): one route of
 * the web server per action, as its contract declares it, the tasks' when the dispatcher follows them, and one for
 * every other path under the base, each handed to the [ApiDispatcher], whose answer goes out as it is.
 *
 * ```kotlin
 * Javalin.create { config ->
 *     ClientAddress.install(config, TrustedProxies(listOf("172.30.0.10")))
 *     Cors.install(config) { allowOrigins("https://shop.example"); exposedHeaders += Api.SERVER_TIMING_HEADER }
 *     JavalinApiRoutes.configure(config, "", registry, ApiDispatcher(registry, tasks))
 *     JavalinApiRoutes.document(config, "/openapi.json", OpenApiWriter(ShopApi.ALL).toJson())
 * }
 * ```
 *
 * Every answer under the base, a refusal included, and every route served [beside] it:
 * - **is answered once its whole body is received.** A route that answers first (a refusal of the path or of the
 *   token) would leave the rest of the body on its way: the server then closes the connection with data unread, which
 *   resets it, and the client may lose the very answer it was sent. A body over the server's limit
 *   (`config.http.maxRequestSize`) is refused, 413, with the API's failure body (`api.INVALID_INPUT`);
 * - **carries the security headers** ([securityHeaders]): `X-Content-Type-Options: nosniff` (the browser does not guess
 *   a type other than the one declared), `X-Frame-Options: DENY` (no page frames the API), `Referrer-Policy:
 *   no-referrer`, and `Cache-Control: no-store` unless the route said how its answer may be kept;
 * - **says the time the server spent on it**: `Server-Timing: total;dur=<ms>`, which the browser's developer tools
 *   show next to the network time; after the `action` metric the dispatcher wrote for an action carried out
 *   (`action;dur=1.234, total;dur=1.500`). A CORS preflight carries the security headers only.
 *
 * The web server takes the first route that matches: a route of another component under the base (a remote view's
 * session id at `/api/session/init`) is registered before these.
 */
object JavalinApiRoutes {

    private val LOG = Log.getLogger("JavalinApiRoutes")

    private const val STARTED_AT = "br.com.wdc.framework.rest.JavalinApiRoutes.startedAt"
    private const val HEADERS_WRITTEN = "br.com.wdc.framework.rest.JavalinApiRoutes.headersWritten"

    /** What a body over the server's limit is refused with. */
    private const val TOO_LARGE = "The request's body is larger than the server takes"

    /** The methods a request under the base may come with that no action has: refused by the dispatcher. */
    private val FALLBACK_METHODS = listOf(HandlerType.GET, HandlerType.POST, HandlerType.PUT, HandlerType.PATCH, HandlerType.DELETE)

    /**
     * Publishes the actions at `<prefix>/api`. A path under it that no action has is answered by the dispatcher, with
     * the API's failure body (404, or 405 with the methods the path has in `Allow`), and the web server takes the first
     * route that matches: another route under `<prefix>/api` is registered before this one.
     *
     * @param prefix `""` or a frontend context (`/react`)
     * @param registry a registry that has started ([ApiRegistry.requireExactly])
     * @param dispatcher its dispatcher
     */
    fun configure(config: JavalinConfig, prefix: String, registry: ApiRegistry, dispatcher: ApiDispatcher) {
        val base = prefix + HttpActionRunner.DEFAULT_BASE_PATH
        beside(config, "$base/*")
        val handler = { ctx: Context -> answer(ctx, base, dispatcher) }
        // a fixed segment goes before a variable one (/products/prices before /products/{productId}), as the
        // dispatcher matches them
        for (contract in registry.contracts.sortedBy { it.routeVariables.size }) {
            config.routes.addHttpHandler(HandlerType.findOrCreate(contract.method.name), base + contract.route, handler)
        }
        if (dispatcher.followsTasks) {
            config.routes.addHttpHandler(HandlerType.GET, "$base${Api.TASKS_ROUTE}/{task}", handler)
            config.routes.addHttpHandler(HandlerType.DELETE, "$base${Api.TASKS_ROUTE}/{task}", handler)
        }
        // after the actions' routes: a path or a method no action has is the dispatcher's to refuse
        for (method in FALLBACK_METHODS) config.routes.addHttpHandler(method, "$base/<rest>", handler)
    }

    /**
     * Answers the requests to [path] (in Javalin's form: `/image/{id}.png`, or a wildcard) as the API answers its own:
     * the whole body received first (413 past the server's limit), the security headers, and `Server-Timing: total`.
     * For a route that is no action, served beside them (a product's image).
     */
    fun beside(config: JavalinConfig, path: String) {
        config.routes.before(path) { ctx -> receive(ctx) }
        config.routes.after(path) { ctx -> writeHeaders(ctx) }
    }

    /**
     * Serves [json], the API's OpenAPI document, at `GET` [path], with the security headers of the API's answers.
     */
    fun document(config: JavalinConfig, path: String, json: String) {
        config.routes.get(path) { ctx ->
            securityHeaders(ctx)
            ctx.contentType("application/json").result(json)
        }
    }

    /**
     * Answers [failure] as the API does ([ApiDispatcher.failureOf]): [status] (its error's, unless told another) with
     * the API's failure body. What a route beside the API answers when it fails, and a server's last handler, for an
     * exception no one else took.
     */
    fun answerFailure(ctx: Context, failure: ApiException, status: Int = failure.error.status) {
        respond(ctx, ApiDispatcher.failureOf(failure, status), base = "")
    }

    /**
     * The security headers every answer of the API carries: no sniffing of the content type, no framing, no referrer,
     * and `Cache-Control: no-store` unless the answer said how it may be kept.
     */
    fun securityHeaders(ctx: Context) {
        val res = ctx.res()
        if (res.getHeader("Cache-Control") == null) res.setHeader("Cache-Control", "no-store")
        res.setHeader("X-Content-Type-Options", "nosniff")
        res.setHeader("X-Frame-Options", "DENY")
        res.setHeader("Referrer-Policy", "no-referrer")
    }

    private fun answer(ctx: Context, base: String, dispatcher: ApiDispatcher) {
        val request = ApiRequest(
            method = ctx.method().name,
            path = ctx.path().removePrefix(base),
            query = ctx.queryParamMap(),
            header = ctx::header,
            body = ctx.bodyAsBytes(),
            clientAddress = ctx.ip(),
        )
        respond(ctx, runBlocking { dispatcher.dispatch(request) }, base)
    }

    /** Sends [response]: a `Location` under the API's base (a task's, `/tasks/<id>`) gets the [base] before it. */
    private fun respond(ctx: Context, response: ApiResponse, base: String) {
        ctx.status(response.status)
        for ((name, value) in response.headers) {
            ctx.header(name, if (name.equals("Location", ignoreCase = true) && value.startsWith("/")) base + value else value)
        }
        ctx.result(response.body)
        response.contentType?.let { type ->
            ctx.contentType(type)
            // bytes are bytes: no charset
            if (!type.startsWith("application/json")) ctx.res().characterEncoding = null
        }
    }

    /**
     * Receives the whole body before anything answers; one over the server's limit is refused (413) here, with the
     * API's failure body, and the request goes no further.
     */
    private fun receive(ctx: Context) {
        // a CORS preflight is the CORS handler's to answer: it says no time
        if (ctx.method() != HandlerType.OPTIONS) ctx.attribute(STARTED_AT, System.nanoTime())
        try {
            ctx.bodyAsBytes()
        } catch (refused: HttpResponseException) {
            // the code the status means; a body too large is told so, another refusal keeps the web server's detail
            val error = Api.Error.ofStatus(refused.status)
            val detail = when {
                refused.status == 413 -> TOO_LARGE
                error == Api.Error.INVALID_INPUT -> refused.message?.takeIf { it.isNotBlank() }
                else -> null
            }
            answerFailure(ctx, ApiException(error, detail), refused.status)
            writeHeaders(ctx)
            ctx.skipRemainingHandlers()
        }
    }

    /** The security headers, and the total time after the action's own, once per request. */
    private fun writeHeaders(ctx: Context) {
        if (ctx.attribute<Boolean>(HEADERS_WRITTEN) == true) return
        ctx.attribute(HEADERS_WRITTEN, true)
        try {
            securityHeaders(ctx)
            val startedAt = ctx.attribute<Long>(STARTED_AT) ?: return
            val total = String.format(Locale.ROOT, "total;dur=%.3f", (System.nanoTime() - startedAt) / 1_000_000.0)
            val res = ctx.res()
            val action = res.getHeader(Api.SERVER_TIMING_HEADER)
            res.setHeader(Api.SERVER_TIMING_HEADER, if (action == null) total else "$action, $total")
        } catch (e: Exception) {
            LOG.error("Failed to write the API's headers of ${ctx.method()} ${ctx.path()}", e)
        }
    }
}
