package br.com.wdc.store.backend.controller

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.util.Defer
import io.javalin.config.JavalinConfig
import io.javalin.websocket.WsContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Development-only live-reload support for the web frontends.
 *
 * Provides two mechanisms:
 * - **WebSocket** at `/__dev/ws` — browser connects to receive reload notifications
 * - **HTTP POST** at `/__dev/notify?context=<name>` — watch script calls after build
 *
 * Uses a monotonic version counter so clients that reconnect after a missed notification can detect the gap and
 * reload immediately.
 */
object DevReloadController {

    private val LOG = Log.getLogger("DevReloadController")

    private val clients: MutableSet<WsContext> = ConcurrentHashMap.newKeySet()
    private val versions = ConcurrentHashMap<String, AtomicLong>()

    fun configure(config: JavalinConfig, cleanUp: Defer) {
        cleanUp.push { stop() }

        // WebSocket endpoint for browser clients
        config.routes.ws("/__dev/ws") { ws ->
            ws.onConnect { ctx ->
                clients.add(ctx)
                // Send current version so client can detect missed notifications
                val context = ctx.queryParam("context")
                val version = getVersion(context)
                ctx.send("{\"type\":\"version\",\"context\":\"${context ?: "*"}\",\"version\":$version}")
                LOG.info(
                    "[DevReload] Browser connected (total: {}), sent version={} for context={}",
                    clients.size, version, context,
                )
            }
            ws.onClose { ctx ->
                clients.remove(ctx)
                LOG.debug("[DevReload] Browser disconnected (total: {})", clients.size)
            }
            ws.onError { ctx -> clients.remove(ctx) }
        }

        // HTTP endpoint for watch scripts to trigger reload
        config.routes.post("/__dev/notify") { ctx ->
            val context = ctx.queryParam("context")
            val version = incrementVersion(context)
            notifyBrowsers(context, version)
            ctx.json(mapOf("status" to "ok", "context" to (context ?: "*"), "version" to version))
        }

        LOG.info("[DevReload] Dev reload endpoints active: ws=/__dev/ws, notify=POST /__dev/notify?context=<name>")
    }

    private fun getVersion(context: String?): Long =
        versions.computeIfAbsent(context ?: "*") { AtomicLong(0) }.get()

    private fun incrementVersion(context: String?): Long =
        versions.computeIfAbsent(context ?: "*") { AtomicLong(0) }.incrementAndGet()

    /** Notifies all connected browsers to reload. */
    private fun notifyBrowsers(context: String?, version: Long) {
        val message = "{\"type\":\"reload\",\"context\":\"${context ?: "*"}\",\"version\":$version}"
        var sent = 0
        for (client in clients) {
            try {
                client.send(message)
                sent++
            } catch (_: Exception) {
                clients.remove(client)
            }
        }
        LOG.info(
            "[DevReload] Reload notification sent to {} browser(s) [context={}, version={}]",
            sent, context ?: "*", version,
        )
    }

    /** Disconnects all browser clients (called on server shutdown). */
    private fun stop() {
        clients.clear()
    }
}
