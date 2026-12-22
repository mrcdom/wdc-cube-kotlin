package br.com.wdc.framework.cube.remote.javalin

import io.javalin.config.JavalinConfig
import io.javalin.http.Context

/**
 * Before a remote client's page (`/index.html`, or `/<context>/index.html` for a client served under a context) is
 * served: keeps the page out of caches, so a deploy reaches the next load.
 *
 * The page carries no session id: a tab with none asks for its own ([SessionInitController]), so two tabs that load at
 * the same instant never share one.
 */
object IndexHtmlController {

    /** Keeps `/index.html` and `/<context>/index.html` of each of [contexts] (the contexts of a remote client) out of caches. */
    fun configure(config: JavalinConfig, vararg contexts: String) {
        config.routes.before("/index.html", ::handle)
        for (context in contexts) config.routes.before("/$context/index.html", ::handle)
    }

    private fun handle(ctx: Context) = noCache(ctx)

    internal fun noCache(ctx: Context) {
        ctx.res().setHeader("Cache-Control", "no-cache, no-store")
        ctx.res().setHeader("Pragma", "no-cache")
        ctx.res().setDateHeader("Expires", 0)
    }
}
