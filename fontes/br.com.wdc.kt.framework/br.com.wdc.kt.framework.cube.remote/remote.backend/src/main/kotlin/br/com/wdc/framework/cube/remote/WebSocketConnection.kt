package br.com.wdc.framework.cube.remote

/**
 * Where a session sends its messages: the client's WebSocket, given by the web server's routes
 * (`framework-cube-remote-backend-javalin` on Javalin).
 */
interface WebSocketConnection {
    fun sendText(text: String)

    /**
     * Whether the socket can still carry a message. A session attached to a closed one is held by nothing: it expires
     * as one with no connection does.
     */
    val isOpen: Boolean get() = true

    /**
     * Closes the socket with [code] (one of the protocol's: [RemoteProtocol.CLOSE_SESSION_INVALID] and the others) and
     * [reason], if it is still open. The client reads the code to know what to do next (reload, stop, reconnect): a
     * transport that cannot say a code closes the socket all the same, and the client reconnects.
     */
    fun close(code: Int, reason: String)

    /**
     * The client's address, as a trusted proxy in front tells it (`X-Real-IP`, which the proxy overwrites; never the
     * first item of `X-Forwarded-For`, which the client chooses), else the socket's; `null` when unknown. From anyone
     * but a trusted proxy, `X-Real-IP` is whatever the client sent, and is not believed.
     */
    val clientIp: String? get() = null
}
