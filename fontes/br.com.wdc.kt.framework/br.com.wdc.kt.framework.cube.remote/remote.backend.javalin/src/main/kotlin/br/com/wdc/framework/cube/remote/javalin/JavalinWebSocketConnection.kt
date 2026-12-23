package br.com.wdc.framework.cube.remote.javalin

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.net.TrustedProxies
import br.com.wdc.framework.cube.remote.WebSocketConnection
import io.javalin.websocket.WsContext
import java.io.IOException
import java.net.InetSocketAddress

internal class JavalinWebSocketConnection(
    private val wsContext: WsContext,
    trustedProxies: TrustedProxies = TrustedProxies.NONE,
) : WebSocketConnection {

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

    /**
     * Read once, as the socket opens: `X-Real-IP` when the socket comes from one of the trusted proxies, which
     * overwrites it with the address that connected to it; the socket's address otherwise.
     */
    override val clientIp: String? = trustedProxies.clientAddress(peerOf(wsContext), wsContext.header("X-Real-IP"))

    private companion object {
        private val LOG = Log.getLogger("JavalinWebSocketConnection")

        /**
         * The address that connected. The first item of X-Forwarded-For will not do for the client's: a proxy appends
         * to what the client sent, so the client chooses it.
         */
        fun peerOf(ctx: WsContext): String? {
            return try {
                (ctx.session.remoteSocketAddress as? InetSocketAddress)?.address?.hostAddress
            } catch (e: Exception) {
                LOG.debug("Could not resolve the WebSocket remote address", e)
                null
            }
        }
    }
}
