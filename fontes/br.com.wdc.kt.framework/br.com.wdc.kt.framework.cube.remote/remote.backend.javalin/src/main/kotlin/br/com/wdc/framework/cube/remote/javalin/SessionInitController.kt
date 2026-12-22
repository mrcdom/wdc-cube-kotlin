package br.com.wdc.framework.cube.remote.javalin

import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.framework.cube.remote.RemoteApplicationRegistry
import io.javalin.config.JavalinConfig
import io.javalin.http.Context

/**
 * `GET /api/session/init`: a new session id signed by the host ([RemoteAppSecurity.newSessionId] of the registry given to [configure]), as
 * `{"appId": "…"}`, each answer another. A page whose tab holds no id asks for one here before it opens the socket
 * (`/dispatcher/<appId>`) and keeps it in the tab's `sessionStorage`, so a reload keeps the session and two tabs that
 * load at the same instant never share one. A client that is not a page (the load generator) asks the same.
 */
object SessionInitController {

    /** The route, at the root as the socket's (a page served under a context asks there), and under each context. */
    const val PATH = "/api/session/init"

    /**
     * Registers the route on [config] for the sessions of [registry]: the ids are signed by its key, and none is handed
     * out while it has its most sessions alive ([RemoteApplicationRegistry.isFull]): `503 {"error":"capacity_exceeded"}`,
     * and the page asks again later. It answers at the root and under each of [contextPaths], as in the Java framework.
     */
    fun configure(config: JavalinConfig, registry: RemoteApplicationRegistry, vararg contextPaths: String) {
        config.routes.get(PATH) { ctx -> handle(ctx, registry) }
        for (context in contextPaths) config.routes.get("/$context$PATH") { ctx -> handle(ctx, registry) }
    }

    private fun handle(ctx: Context, registry: RemoteApplicationRegistry) {
        IndexHtmlController.noCache(ctx)
        ctx.contentType("application/json")
        if (registry.isFull) {
            ctx.status(503).result("{\"error\":\"capacity_exceeded\"}")
            return
        }
        val security = registry.security
        // Base62 and a dot: nothing to escape
        ctx.result("{\"appId\":\"${security.newSessionId()}\"}")
    }
}
