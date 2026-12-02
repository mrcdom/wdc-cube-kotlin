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
}
