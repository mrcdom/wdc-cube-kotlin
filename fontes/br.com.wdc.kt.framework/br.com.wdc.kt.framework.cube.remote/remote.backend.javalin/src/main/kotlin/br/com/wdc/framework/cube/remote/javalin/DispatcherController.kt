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
 * The WebSocket of the remote clients, `ws://…/dispatcher/{id}` (and `/<context>/dispatcher/{id}`), on Javalin: it hands each socket, each message and
 * each close to the [RemoteDispatcher] of [registry], which holds the protocol. What is Javalin's stays here: the
 * route, the automatic pings, and one [JavalinWebSocketConnection] per socket, handed over for each of its callbacks.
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
         */
        fun configure(
            config: JavalinConfig,
            registry: RemoteApplicationRegistry,
            vararg contextPaths: String,
            trustedProxies: TrustedProxies = TrustedProxies.NONE,
        ) {
            val controller = DispatcherController(registry, trustedProxies)
            for (path in listOf("") + contextPaths.map { "/$it" }) {
                config.routes.ws("$path/dispatcher/{id}") { ws ->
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
            dispatcher.connected(ctx.pathParam("id"), connection)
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
            dispatcher.received(ctx.pathParam("id"), connection, ctx.message())
        } catch (e: Exception) {
            LOG.error("Error during WebSocket message", e)
        }
    }

    /** A piece of a file the session asked its client for. */
    private fun onBinaryMessage(ctx: WsBinaryMessageContext) {
        try {
            val connection = connections[ctx.sessionId()] ?: return
            dispatcher.receivedBinary(ctx.pathParam("id"), connection, ctx.data())
        } catch (e: Exception) {
            LOG.error("Error during WebSocket binary message", e)
        }
    }

    private fun onClose(ctx: WsCloseContext) {
        try {
            ctx.disableAutomaticPings()
            val connection = connections.remove(ctx.sessionId()) ?: return
            dispatcher.closed(ctx.pathParam("id"), connection)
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
            val appId = RemoteAppSecurity.logName(ctx.pathParam("id"))
            if (RemoteDispatcher.isDisconnection(error)) {
                LOG.debug("WebSocket closed abruptly for session {}: {}", appId, error?.message)
            } else {
                LOG.warn("WebSocket error for session {}: {}", appId, error?.toString())
            }
        } catch (e: Exception) {
            LOG.error("Error in WebSocket error handler", e)
        }
    }
}
