package br.com.wdc.framework.cube.remote.javalin

import br.com.wdc.framework.commons.log.Log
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
 * first, [IndexHtmlController]), hands each message to the session's application — made on the first one — and, when
 * the socket closes, releases a session that does not outlive its connection.
 *
 * A client that reconnects replaces the connection, and the close of the old one may come after the new one's
 * connect: the handler is taken over ([takeOver]) and let go of ([onClose]) in one step each, under the controller's
 * map, and the application is attached only the connection the handler holds ([attachTo]). A message of a connection
 * already replaced is not read.
 */
internal class DispatcherHandler(
    private val appId: String,
    private val registry: RemoteApplicationRegistry,
) {

    companion object {
        private val LOG = Log.getLogger("DispatcherHandler")
        private const val CLOSE_SESSION_INVALID = 4001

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
    private var wsSession: WebSocketConnection? = null

    @Volatile
    private var activeWsSessionId: String? = null

    /** The connection [ctx] is the session's from now on (called under the controller's map). */
    @Synchronized
    fun takeOver(ctx: WsConnectContext) {
        activeWsSessionId = ctx.sessionId()
        wsSession = JavalinWebSocketConnection(ctx)
    }

    /** Attaches the handler's connection to [app], if [wsId] is still that connection. `false`: the session is gone. */
    @Synchronized
    private fun attachTo(app: RemoteApplication, wsId: String): Boolean {
        val connection = wsSession
        if (connection == null || wsId != activeWsSessionId) return true // replaced: the newer one attaches its own
        return app.remote.attach(connection)
    }

    fun onConnectOpen(ctx: WsConnectContext) {
        try {
            val sessionId = ctx.pathParam("id")
            if (sessionId.isBlank() || sessionId != appId) {
                LOG.warn("WebSocket connection rejected: session ID mismatch")
                ctx.closeSession(CLOSE_SESSION_INVALID, "reload_required")
                return
            }

            // the id the page got from the host: a random part and the host's signature of it
            if (!RemoteAppSecurity.isSessionId(appId)) {
                LOG.warn("WebSocket connection rejected: invalid session ID signature")
                ctx.closeSession(CLOSE_SESSION_INVALID, "reload_required")
                return
            }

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
        val wsId = ctx.sessionId()
        if (wsId != activeWsSessionId) return // a connection a newer one replaced

        val request = parseRequest(ctx.message()) ?: return

        val started = System.nanoTime()
        var failed = true
        try {
            val app = appFor(request, wsId) ?: return
            try {
                app.remote.sendResponse(request)
                failed = false
            } catch (processingError: Exception) {
                if (isDisconnection(processingError)) {
                    // the client went away under the answer: what it did not get waits for its next connection
                    LOG.debug("Session {}: the client dropped while it was answered", RemoteAppSecurity.logName(appId))
                    failed = false
                } else {
                    app.alertUnexpectedError(LOG, "Could not process the request", processingError)
                }
            }
        } catch (e: Exception) {
            LOG.error("Unexpected error in WebSocket message handler", e)
        } finally {
            registry.messageHandled(System.nanoTime() - started, failed)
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

            val app = registry.get(appId)
            // the application lets go of this connection only: one a reconnection attached meanwhile stays
            if (app != null && app.remote.detach(connection) && !app.keepsSessionWithoutConnection()) {
                LOG.debug("Releasing non-authenticated session: {}", RemoteAppSecurity.logName(appId))
                app.release()
            }
            LOG.debug("WebSocket connection closed for session: {}", RemoteAppSecurity.logName(appId))
        } catch (e: Exception) {
            LOG.warn("Error during WebSocket close", e)
        }
    }

    fun onError(ctx: WsErrorContext) {
        try {
            ctx.disableAutomaticPings()
            val error = ctx.error()

            // The connection failed under a write or a read (the client went away, the network dropped it): routine,
            // and nothing failed in the session — its user, once reconnected, gets no alert
            if (isDisconnection(error)) {
                LOG.debug("WebSocket closed abruptly for session {}: {}", RemoteAppSecurity.logName(appId), error?.message)
                return
            }

            val app = registry.get(appId)
            if (app != null && error != null) {
                app.alertUnexpectedError(LOG, "Connection error", error)
            } else {
                LOG.warn("WebSocket error for session {}: {}", RemoteAppSecurity.logName(appId), error?.message, error)
            }
        } catch (e: Exception) {
            LOG.error("Error in WebSocket error handler", e)
        }
    }

    /**
     * The session's application for [request], with this handler's connection attached when the request is the
     * connection's handshake (or made the application). `null` when the session could not be attached.
     */
    private fun appFor(request: Map<String, Any?>, wsId: String): RemoteApplication? {
        repeat(3) {
            val existing = registry.get(appId)
            val app = existing ?: registry.getOrCreate(appId, request)
            app.remote.extendLife()
            val handshake = request["clientKey"] is String
            if (existing != null && !handshake && app.remote.wsSession != null) return app
            if (attachTo(app, wsId)) {
                // its client is here again: with several instances, the others let go of their copy
                if (existing != null && handshake) registry.arrived(appId)
                return app
            }
            // let go of at this very moment (it was idle): the next turn makes it anew
            Thread.onSpinWait()
        }
        LOG.warn("Session {}: could not attach the connection", RemoteAppSecurity.logName(appId))
        return null
    }
}
