package br.com.wdc.framework.cube.remote.javalin

import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import io.javalin.config.JavalinConfig
import io.javalin.http.Context

/**
 * `GET /api/session/init`: a new session id signed by the host ([RemoteAppSecurity.newSessionId]), as
 * `{"appId": "…"}`, each answer another. A page whose tab holds no id asks for one here before it opens the socket
 * (`/dispatcher/<appId>`) and keeps it in the tab's `sessionStorage`, so a reload keeps the session and two tabs that
 * load at the same instant never share one. A client that is not a page (the load generator) asks the same.
 */
object SessionInitController {

    /** The route, at the root as the socket's: a page served under a context asks there too. */
    const val PATH = "/api/session/init"

    /** Registers the route on [config]. */
    fun configure(config: JavalinConfig) {
        config.routes.get(PATH, ::handle)
    }

    private fun handle(ctx: Context) {
        IndexHtmlController.noCache(ctx)
        ctx.contentType("application/json")
        // Base62 and a dot: nothing to escape
        ctx.result("{\"appId\":\"${RemoteAppSecurity.newSessionId()}\"}")
    }
}
