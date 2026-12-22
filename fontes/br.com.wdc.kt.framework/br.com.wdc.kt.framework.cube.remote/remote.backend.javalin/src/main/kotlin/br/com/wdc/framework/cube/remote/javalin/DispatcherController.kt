package br.com.wdc.framework.cube.remote.javalin

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.framework.cube.remote.RemoteApplicationRegistry
import br.com.wdc.framework.cube.remote.RemoteProtocol
import io.javalin.config.JavalinConfig
import io.javalin.websocket.WsCloseContext
import io.javalin.websocket.WsConnectContext
import io.javalin.websocket.WsErrorContext
import io.javalin.websocket.WsMessageContext
import java.util.concurrent.ConcurrentHashMap

/**
 * The WebSocket of the remote clients, `ws://…/dispatcher/{id}`: one [DispatcherHandler] per session id, which checks
 * the id's signature on connect and hands each message to the session of [registry].
 */
class DispatcherController(private val registry: RemoteApplicationRegistry) {

    companion object {
        private val LOG = Log.getLogger("DispatcherController")

        /** Registers the WebSocket route on [config], for the sessions of [registry]. */
        fun configure(config: JavalinConfig, registry: RemoteApplicationRegistry) {
            val controller = DispatcherController(registry)
            config.routes.ws("/dispatcher/{id}") { ws ->
                ws.onConnect { ctx -> controller.onConnect(ctx) }
                ws.onMessage { ctx -> controller.onMessage(ctx) }
                ws.onClose { ctx -> controller.onClose(ctx) }
                ws.onError { ctx -> controller.onError(ctx) }
            }
        }
    }

    private val handlers = ConcurrentHashMap<String, DispatcherHandler>()

    private fun onConnect(ctx: WsConnectContext) {
        try {
            val sessionId = ctx.pathParam("id")
            // the id the page got from the host: a random part and the host's signature of it. A socket of any other
            // id is closed before it takes a handler: it must not replace the connection of a session it is not of
            if (sessionId.isBlank() || !RemoteAppSecurity.isSessionId(sessionId)) {
                LOG.warn("WebSocket connection rejected: invalid session ID signature")
                ctx.closeSession(RemoteProtocol.CLOSE_SESSION_INVALID, "reload_required")
                return
            }
            // The connection takes the session's handler over in the same step that finds it: a close of the previous
            // connection, coming at the same time, then sees it superseded and leaves the handler in place
            val handler = handlers.compute(sessionId) { id, current ->
                (current ?: DispatcherHandler(id, registry)).also { it.takeOver(ctx) }
            }!!
            handler.onConnectOpen(ctx)
            LOG.debug("WebSocket dispatcher connected for session: {}", RemoteAppSecurity.logName(sessionId))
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
            // only a connection makes a handler: a message of one already closed finds none
            handlers[ctx.pathParam("id")]?.onMessage(ctx)
        } catch (e: Throwable) {
            LOG.error("Error during WebSocket message", e)
        }
    }

    private fun onClose(ctx: WsCloseContext) {
        try {
            handlers[ctx.pathParam("id")]?.onClose(ctx, handlers)
        } catch (e: Exception) {
            LOG.warn("Error during WebSocket close", e)
        }
    }

    private fun onError(ctx: WsErrorContext) {
        try {
            handlers[ctx.pathParam("id")]?.onError(ctx)
        } catch (e: Exception) {
            LOG.error("Error in WebSocket error handler", e)
        }
    }
}
