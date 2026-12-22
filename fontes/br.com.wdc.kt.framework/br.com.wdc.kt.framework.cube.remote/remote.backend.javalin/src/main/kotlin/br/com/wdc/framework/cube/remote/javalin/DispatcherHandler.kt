package br.com.wdc.framework.cube.remote.javalin

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.cube.remote.CapacityExceededException
import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.framework.cube.remote.RemoteApplication
import br.com.wdc.framework.cube.remote.RemoteApplicationRegistry
import br.com.wdc.framework.cube.remote.WebSocketConnection
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.ToNumberPolicy
import com.google.gson.reflect.TypeToken
import io.javalin.websocket.WsCloseContext
import io.javalin.websocket.WsConnectContext
import io.javalin.websocket.WsErrorContext
import io.javalin.websocket.WsMessageContext
import br.com.wdc.framework.cube.remote.RemoteProtocol
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * One client session's connection: checks the session id on connect (its second half is the host's signature of the
 * first, [SessionInitController]), hands each message to the session's application — made on the first handshake — and, when
 * the socket closes, leaves a session that does not outlive its connection the wait for its client
 * ([RemoteApplicationSupport.GRACE_AFTER_DROP]), after which the registry's cleanup releases it.
 *
 * A client that reconnects replaces the connection — the one replaced is closed, told it was taken over —, and the
 * close of the old one may come after the new one's connect: the handler is taken over ([takeOver]) and let go of ([onClose]) in one step each, under the controller's
 * map. Each message goes to the session with the connection it came on, and the session reads it only if that is its
 * connection — which a connection becomes with its handshake (`RemoteApplicationSupport.receive`).
 */
internal class DispatcherHandler(
    private val appId: String,
    private val registry: RemoteApplicationRegistry,
) {

    companion object {
        private val LOG = Log.getLogger("DispatcherHandler")

        private val GSON: Gson = GsonBuilder()
            .serializeNulls()
            .setObjectToNumberStrategy(ToNumberPolicy.DOUBLE)
            .create()

        private val REQUEST_TYPE = object : TypeToken<Map<String, Any?>>() {}

        /**
         * Whether the error is the connection's: the socket's input or output failing (`IOException` — a closed
         * channel, a broken pipe, a reset), alone or as the cause of another. The client went away, or the network
         * dropped it: routine, and nothing failed in the session.
         */
        internal fun isDisconnection(error: Throwable?): Boolean {
            var e = error
            var depth = 0
            while (e != null && depth++ < 16) {
                if (e is IOException && e.message != SENDING_RESPONSE) return true
                e = e.cause
            }
            return false
        }

        /** The wrapper `RemoteApplicationSupport.sendResponse` puts around whatever failed: not the socket's own. */
        private const val SENDING_RESPONSE = "Sending response"

        private fun firstLine(text: String?): String {
            val line = text?.lineSequence()?.firstOrNull() ?: return ""
            return if (line.length > 200) line.substring(0, 200) + "…" else line
        }
    }

    /** The connection the session is on, and its id: set when a connection takes the handler over, cleared when it closes. */
    @Volatile
    private var wsSession: JavalinWebSocketConnection? = null

    @Volatile
    private var activeWsSessionId: String? = null

    /**
     * The connection [ctx] is the session's from now on (called under the controller's map). The one it replaces —
     * whose close may come late, or never — is let go of by the session at once: it must not stay attached, dead.
     * And it is closed, with a code of its own ([RemoteProtocol.CLOSE_SESSION_REPLACED]): when it is another page's (a tab duplicated
     * with its session id), that page is told it lost the session, instead of sending messages nobody reads.
     */
    @Synchronized
    fun takeOver(ctx: WsConnectContext) {
        val replaced = wsSession
        activeWsSessionId = ctx.sessionId()
        wsSession = JavalinWebSocketConnection(ctx)
        if (replaced == null) return
        registry.get(appId)?.remote?.detach(replaced)
        try {
            replaced.close(
                code = RemoteProtocol.CLOSE_SESSION_REPLACED,
                reason = "session_replaced",
            )
        } catch (e: Exception) {
            LOG.debug("Closing the connection replaced in session {}: {}", RemoteAppSecurity.logName(appId), e.message)
        }
    }

    /** The handler's connection, if [wsId] is still it. */
    @Synchronized
    private fun connectionOf(wsId: String): WebSocketConnection? = wsSession?.takeIf { wsId == activeWsSessionId }

    fun onConnectOpen(ctx: WsConnectContext) {
        try {
            ctx.enableAutomaticPings(15, TimeUnit.SECONDS)
            LOG.debug("WebSocket connection established for session: {} (wsId: {})", RemoteAppSecurity.logName(appId), ctx.sessionId())
        } catch (e: Exception) {
            LOG.error("Error during WebSocket connection open", e)
            try {
                ctx.closeSession()
            } catch (closeError: Exception) {
                LOG.warn("Error closing session after error", closeError)
            }
        }
    }

    fun onMessage(ctx: WsMessageContext) {
        val connection = connectionOf(ctx.sessionId()) ?: return // a connection a newer one replaced

        val request = parseRequest(ctx.message()) ?: return

        val started = System.nanoTime()
        var failed = true
        var app: RemoteApplication? = null
        try {
            failed = !handle(connection, request) { app = it }
        } catch (processingError: Exception) {
            val failing = app
            if (failing != null && registry.get(appId) == null) {
                // a session that could not start was let go of: its page, already past its handshake, would be refused
                // as an outdated client. Its connection closes, and the page connects again with the same id, as after
                // any drop: the next handshake makes the session, with what the page keeps and the address it is at.
                // Before the test of a drop: a failure of the server's own sockets (a database down) would pass for one
                failing.alertUnexpectedError(LOG, "Could not start the session", processingError)
                closeAsNotMade(connection)
            } else if (isDisconnection(processingError)) {
                // the client went away under the answer: its next connection gets every view again
                LOG.debug("Session {}: the client dropped while it was answered", RemoteAppSecurity.logName(appId))
                failed = false
            } else if (failing != null) {
                failing.alertUnexpectedError(LOG, "Could not process the request", processingError)
            } else {
                LOG.error("Unexpected error in WebSocket message handler", processingError)
            }
        } finally {
            registry.messageHandled(System.nanoTime() - started, failed)
        }
    }

    /**
     * Hands [request] to the session's application, making it if this host has none. A session let go of at this
     * very moment (it was idle: [RemoteApplicationRegistry.releaseIfIdle]) leaves the registry at once, and the next
     * turn makes it anew. `false` when the message could not be handed over.
     */
    private fun handle(connection: WebSocketConnection, request: Map<String, Any?>, using: (RemoteApplication) -> Unit): Boolean {
        val handshake = (request["clientKey"] as? String)?.isNotBlank() == true
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        while (true) {
            val existing = registry.get(appId)
            if (existing == null && !handshake) {
                // no session, and a connection that has not said who it is: it makes none, and goes nowhere
                refuse(connection, request)
                return true
            }
            val app = existing ?: try {
                registry.getOrCreate(appId, request)
            } catch (full: CapacityExceededException) {
                // the host has its most sessions alive: the client connects again later
                LOG.warn("Session {} not made: {}", RemoteAppSecurity.logName(appId), full.message)
                closeQuietly(connection, RemoteProtocol.CLOSE_CAPACITY_EXCEEDED, "capacity_exceeded")
                return true
            } catch (notMade: RuntimeException) {
                // the application itself could not be made: its page, whose handshake goes unanswered, connects again
                LOG.error("Making session {}", RemoteAppSecurity.logName(appId), notMade)
                closeAsNotMade(connection)
                return false
            }
            using(app)
            app.remote.extendLife()
            if (app.remote.receive(connection, request)) {
                // its client is here again: with several instances, the others let go of their copy
                if (existing != null && handshake) registry.arrived(appId)
                return true
            }
            if (System.nanoTime() > deadline) {
                LOG.warn("Session {}: could not hand a message to it", RemoteAppSecurity.logName(appId))
                return false
            }
            Thread.sleep(2)
        }
    }

    private fun closeAsNotMade(connection: WebSocketConnection) {
        LOG.warn("Session {} could not be made: its client connects again to make it", RemoteAppSecurity.logName(appId))
        closeQuietly(connection, RemoteProtocol.CLOSE_SESSION_NOT_MADE, "session_not_made")
    }

    private fun closeQuietly(connection: WebSocketConnection, code: Int, reason: String) {
        try {
            connection.close(code, reason)
        } catch (e: Exception) {
            LOG.debug("Closing the connection of session {}: {}", RemoteAppSecurity.logName(appId), e.message)
        }
    }

    /**
     * The answer to a message that came before any handshake, when the host has no session of this id: the same a
     * session gives a connection it cannot talk to yet — the versions the host speaks.
     */
    private fun refuse(connection: WebSocketConnection, request: Map<String, Any?>) {
        val answer = linkedMapOf(
            "requestId" to (RemoteProtocol.requestIdOf(request["requestId"]) ?: 0L),
            "error" to RemoteProtocol.UNSUPPORTED,
            "protocols" to RemoteProtocol.SUPPORTED,
        )
        try {
            connection.sendText(GSON.toJson(answer))
        } finally {
            connection.close(RemoteProtocol.CLOSE_UNSUPPORTED_PROTOCOL, "unsupported_protocol")
        }
    }

    /**
     * The message as the protocol defines it ([RemoteProtocol.malformed]); anything else is the client's mistake,
     * discarded with one line in the log — not a failure of this host, and nothing the user did.
     */
    private fun parseRequest(jsonRequest: String): Map<String, Any?>? {
        val request: Map<String, Any?>? = try {
            GSON.fromJson(jsonRequest, REQUEST_TYPE.type)
        } catch (parseError: RuntimeException) {
            return discarded("not a JSON object: ${firstLine(parseError.message)}")
        }
        RemoteProtocol.malformed(request)?.let { return discarded(it) }
        return request
    }

    private fun discarded(why: String): Map<String, Any?>? {
        LOG.warn("Discarded a WebSocket message of session {}: {}", RemoteAppSecurity.logName(appId), why)
        return null
    }

    fun onClose(ctx: WsCloseContext, handlers: ConcurrentHashMap<String, DispatcherHandler>) {
        try {
            ctx.disableAutomaticPings()

            val closingWsId = ctx.sessionId()
            // Leaves the handlers only while this is still the session's connection, in one step with the check: a
            // reconnection taking the handler over at the same time is either before it (and the close is ignored)
            // or after it (and gets a handler of its own)
            var closed: WebSocketConnection? = null
            handlers.computeIfPresent(appId) { _, current ->
                synchronized(this) {
                    if (current !== this || closingWsId != activeWsSessionId) {
                        current
                    } else {
                        closed = wsSession
                        activeWsSessionId = null
                        wsSession = null
                        null
                    }
                }
            }
            val connection = closed
            if (connection == null) {
                LOG.debug("Ignoring close for superseded WebSocket session: {}", closingWsId)
                return
            }

            val app = registry.get(appId) ?: return
            // the application lets go of this connection only: one a reconnection attached meanwhile stays
            app.remote.detach(connection)
            // a session that does not outlive its connection waits a moment for its client, from the handler's last
            // one, even when that was not the one attached: the session may have been left on a socket that closed
            // before (its handshake was still running when this one took its place), or never have had one. The
            // cleanup releases it then, only if no open connection holds it, in one step with one attaching
            if (!app.keepsSessionWithoutConnection()) {
                app.remote.shortenLife()
                LOG.debug("Session {} without a connection: released unless its client comes back", RemoteAppSecurity.logName(appId))
            }
            LOG.debug("WebSocket connection closed for session: {}", RemoteAppSecurity.logName(appId))
        } catch (e: Exception) {
            LOG.warn("Error during WebSocket close", e)
        }
    }

    /**
     * The connection failed: under a write or a read (the client went away, the network dropped it), by its idle
     * timeout, or on a frame the client got wrong (too large, not UTF-8). All of it is the connection's, routine or
     * the client's mistake — nothing failed in the session, and its user, once reconnected, gets no alert.
     */
    fun onError(ctx: WsErrorContext) {
        try {
            ctx.disableAutomaticPings()
            val error = ctx.error()
            if (isDisconnection(error)) {
                LOG.debug("WebSocket closed abruptly for session {}: {}", RemoteAppSecurity.logName(appId), error?.message)
            } else {
                LOG.warn("WebSocket error for session {}: {}", RemoteAppSecurity.logName(appId), error?.toString())
            }
        } catch (e: Exception) {
            LOG.error("Error in WebSocket error handler", e)
        }
    }
}
