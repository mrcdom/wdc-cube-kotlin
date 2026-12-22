package br.com.wdc.framework.cube.remote.javalin

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.remote.WebSocketConnection
import io.javalin.websocket.WsContext
import java.io.IOException
import java.net.InetSocketAddress

internal class JavalinWebSocketConnection(private val wsContext: WsContext) : WebSocketConnection {

    /**
     * Sends [text]. Jetty tells a failed write to a callback, not to the caller: a send to a socket that is going
     * away looks like any other. The one case known here — the socket already closed — is told as an `IOException`;
     * for the rest, a new connection gets every view again.
     */
    @Synchronized
    override fun sendText(text: String) {
        if (!wsContext.session.isOpen) throw IOException("The WebSocket is closed")
        wsContext.send(text)
    }

    override val isOpen: Boolean get() = wsContext.session.isOpen

    override fun close(code: Int, reason: String) {
        if (wsContext.session.isOpen) wsContext.closeSession(code, reason)
    }

    /** Read once, as the socket opens: `X-Real-IP`, which the proxy in front overwrites, else the socket's address. */
    override val clientIp: String? = resolveClientIp(wsContext)

    private companion object {
        private val LOG = Log.getLogger("JavalinWebSocketConnection")

        fun resolveClientIp(ctx: WsContext): String? {
            // the first item of X-Forwarded-For will not do: a proxy appends to what the client sent, so the client
            // chooses it
            ctx.header("X-Real-IP")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
            return try {
                (ctx.session.remoteSocketAddress as? InetSocketAddress)?.address?.hostAddress
            } catch (e: Exception) {
                LOG.debug("Could not resolve the WebSocket remote address", e)
                null
            }
        }
    }
}
