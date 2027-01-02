package br.com.wdc.framework.cube.remote.javalin

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.Download
import br.com.wdc.framework.cube.remote.RemoteApplicationRegistry
import io.javalin.config.JavalinConfig
import io.javalin.http.Context
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Serves the downloads a session's scopes offered ([Download]), at the address the host wrote for each one:
 * `GET /dispatcher/<route>/download/<n>?exp=…&sig=…`, under each context path too. The route (of the session's id,
 * [br.com.wdc.framework.cube.remote.RemoteAppSecurity.routeOf]) finds the session, and the signature, its session's,
 * gives the file: the address is good for its session only, until it expires; any other answers 404, and so does a
 * session that is gone. The path starts with the socket's, so a load balancer that routes a session's socket by it
 * routes its downloads with it.
 *
 * The answer is never cached, never sniffed for another type, and runs nothing: a file a user sent, served back,
 * cannot act as the page (`Content-Security-Policy: sandbox`). Once it is written, the download is fetched
 * ([Download.fetched]): a [br.com.wdc.framework.cube.Scope.downloadProp] that held it empties.
 */
object DownloadController {

    private val LOG = Log.getLogger("DownloadController")

    /** Registers the route on [config] for the sessions of [registry], at the root and under each of [contextPaths]. */
    fun configure(config: JavalinConfig, registry: RemoteApplicationRegistry, vararg contextPaths: String) {
        for (path in listOf("") + contextPaths.map { "/$it" }) {
            config.routes.get("$path/dispatcher/{route}/download/{download}") { ctx -> handle(ctx, registry) }
        }
    }

    private fun handle(ctx: Context, registry: RemoteApplicationRegistry) {
        IndexHtmlController.noCache(ctx)
        ctx.header("X-Content-Type-Options", "nosniff")
        // the route finds the session; the address's own signature, the session's, is what gives the file
        val app = registry.security.sessionIdOfRoute(ctx.pathParam("route"))?.let(registry::get)
        val download = app?.remote?.findDownload(
            ctx.pathParam("download"), ctx.queryParam("exp") ?: "", ctx.queryParam("sig") ?: "",
        )
        if (app == null || download == null) {
            ctx.status(404).result("")
            return
        }
        val content = try {
            app.remote.downloadContent(download)
        } catch (e: Exception) {
            LOG.error("The download ${download.name} could not be read", e)
            ctx.status(500).result("")
            return
        }
        ctx.header("Content-Security-Policy", "sandbox; default-src 'none'")
        ctx.header("Content-Disposition", disposition(download))
        ctx.contentType(download.type.ifBlank { "application/octet-stream" })
        ctx.header("Content-Length", content.size.toString())
        // written here, not after the handler: a transfer the client drops leaves the download offered, to fetch again
        try {
            ctx.res().outputStream.use { it.write(content) }
        } catch (e: IOException) {
            LOG.debug("The download {} was not taken whole: {}", download.name, e.message)
            return
        }
        app.remote.downloadFetched(download)
    }

    /** `attachment` or `inline`, with the name in ASCII and, for any other, in UTF-8 (RFC 6266). */
    internal fun disposition(download: Download): String {
        val name = download.name
        val ascii = name.replace(Regex("[^\\x20-\\x7e]|[\"\\\\]"), "_")
        val encoded = URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20")
        return (if (download.isInline) "inline" else "attachment") + "; filename=\"$ascii\"; filename*=UTF-8''$encoded"
    }
}
