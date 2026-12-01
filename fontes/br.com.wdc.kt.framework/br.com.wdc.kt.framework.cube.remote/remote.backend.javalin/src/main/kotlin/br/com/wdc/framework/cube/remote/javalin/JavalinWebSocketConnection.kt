package br.com.wdc.framework.cube.remote.javalin

import br.com.wdc.framework.cube.remote.WebSocketConnection
import io.javalin.websocket.WsContext
import java.io.IOException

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
}
