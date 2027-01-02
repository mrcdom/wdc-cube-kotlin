package br.com.wdc.framework.cube.remote.javalin

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.net.TrustedProxies
import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.framework.cube.remote.RemoteApplicationRegistry
import br.com.wdc.framework.cube.remote.RemoteDispatcher
import io.javalin.config.JavalinConfig
import io.javalin.websocket.WsBinaryMessageContext
import io.javalin.websocket.WsCloseContext
import io.javalin.websocket.WsConnectContext
import io.javalin.websocket.WsErrorContext
import io.javalin.websocket.WsMessageContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * The WebSocket of the remote clients, `ws://…/dispatcher/{route}` (and `/<context>/dispatcher/{route}`), on Javalin:
 * the route of the session's id ([RemoteAppSecurity.routeOf]), which opens nothing. It hands each socket, each message
 * and each close to the [RemoteDispatcher] of [registry], which holds the protocol and takes the session once the
 * handshake proves its whole id. What is Javalin's stays here: the route, the check before the upgrade
 * ([UpgradePolicy]: a socket it refuses never opens), the automatic pings, and one [JavalinWebSocketConnection] per
 * socket, handed over for each of its callbacks.
 */
class DispatcherController(
    registry: RemoteApplicationRegistry,
    private val trustedProxies: TrustedProxies = TrustedProxies.NONE,
) {

    companion object {
        private val LOG = Log.getLogger("DispatcherController")

        /**
         * Registers the WebSocket route on [config], for the sessions of [registry]: at the root, and under each of
         * [contextPaths] (a client served behind a proxy that forwards only its context). A
         * socket's client address is its `X-Real-IP` only when it comes from one of [trustedProxies]
         * ([JavalinWebSocketConnection.clientIp]), as the REST's (`ClientAddress`).
         *
         * Before the upgrade, a socket is refused with `403` when its `Origin` names neither the request's own host
         * nor one [allowedOrigins] accepts (an app's own origin, `tauri://localhost`, or a WebView's; a client that
         * is no browser sends none, and passes), and, with [requireTls], when it came neither over TLS nor through a
         * trusted proxy that ended TLS (`X-Forwarded-Proto: https`); a client on this machine always passes. The
         * connection's key is agreed by an unauthenticated ECDH: only TLS keeps an active attacker on the way from
         * reading and changing it, so a host in production requires it.
         */
        fun configure(
            config: JavalinConfig,
            registry: RemoteApplicationRegistry,
            vararg contextPaths: String,
            trustedProxies: TrustedProxies = TrustedProxies.NONE,
            allowedOrigins: (String) -> Boolean = { false },
            requireTls: Boolean = false,
        ) {
            val policy = UpgradePolicy(trustedProxies).apply {
                allowOrigins(allowedOrigins)
                requireTls(requireTls)
            }
            configure(config, registry, contextPaths, trustedProxies, policy)
        }

        /** Registers the WebSocket route as above, each upgrade checked by [policy], which its holder may change. */
        internal fun configure(
            config: JavalinConfig,
            registry: RemoteApplicationRegistry,
            contextPaths: Array<out String>,
            trustedProxies: TrustedProxies,
            policy: UpgradePolicy,
        ) {
            val controller = DispatcherController(registry, trustedProxies)
            for (path in listOf("") + contextPaths.map { "/$it" }) {
                config.routes.wsBeforeUpgrade("$path/dispatcher/{route}") { ctx -> policy.check(ctx) }
                config.routes.ws("$path/dispatcher/{route}") { ws ->
                    ws.onConnect { ctx -> controller.onConnect(ctx) }
                    ws.onMessage { ctx -> controller.onMessage(ctx) }
                    ws.onBinaryMessage { ctx -> controller.onBinaryMessage(ctx) }
                    ws.onClose { ctx -> controller.onClose(ctx) }
                    ws.onError { ctx -> controller.onError(ctx) }
                }
            }
        }
    }

    private val dispatcher = RemoteDispatcher(registry)

    /** The connection of each open socket, by its Javalin id: one object for all of its callbacks. */
    private val connections = ConcurrentHashMap<String, JavalinWebSocketConnection>()

    private fun onConnect(ctx: WsConnectContext) {
        try {
            val connection = JavalinWebSocketConnection(ctx, trustedProxies)
            connections[ctx.sessionId()] = connection
            ctx.enableAutomaticPings(15, TimeUnit.SECONDS)
            dispatcher.connected(ctx.pathParam("route"), connection)
        } catch (e: Exception) {
            LOG.error("Error during WebSocket connect", e)
            try {
                ctx.closeSession()
            } catch (closeErr: Exception) {
                LOG.warn("Error closing session", closeErr)
            }
        }
    }

    private fun onMessage(ctx: WsMessageContext) {
        try {
            // a message of a socket already closed finds no connection
            val connection = connections[ctx.sessionId()] ?: return
            dispatcher.received(ctx.pathParam("route"), connection, ctx.message())
        } catch (e: Exception) {
            LOG.error("Error during WebSocket message", e)
        }
    }

    /** A piece of a file the session asked its client for. */
    private fun onBinaryMessage(ctx: WsBinaryMessageContext) {
        try {
            val connection = connections[ctx.sessionId()] ?: return
            dispatcher.receivedBinary(ctx.pathParam("route"), connection, ctx.data())
        } catch (e: Exception) {
            LOG.error("Error during WebSocket binary message", e)
        }
    }

    private fun onClose(ctx: WsCloseContext) {
        try {
            ctx.disableAutomaticPings()
            val connection = connections.remove(ctx.sessionId()) ?: return
            dispatcher.closed(ctx.pathParam("route"), connection)
        } catch (e: Exception) {
            LOG.warn("Error during WebSocket close", e)
        }
    }

    /**
     * The connection failed: under a write or a read (the client went away, the network dropped it), by its idle
     * timeout, or on a frame the client got wrong (too large, not UTF-8). All of it is the connection's, routine or
     * the client's mistake — nothing failed in the session, and its user, once reconnected, gets no alert.
     */
    private fun onError(ctx: WsErrorContext) {
        try {
            ctx.disableAutomaticPings()
            val error = ctx.error()
            val session = RemoteAppSecurity.logName(ctx.pathParam("route"))
            if (RemoteDispatcher.isDisconnection(error)) {
                LOG.debug("WebSocket closed abruptly for session {}: {}", session, error?.message)
            } else {
                LOG.warn("WebSocket error for session {}: {}", session, error?.toString())
            }
        } catch (e: Exception) {
            LOG.error("Error in WebSocket error handler", e)
        }
    }
}
