package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.function.Registration
import br.com.wdc.framework.commons.log.Log
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.ToNumberPolicy
import com.google.gson.reflect.TypeToken
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The remote protocol between the sockets and the sessions, with no web server: a route hands it each socket of a
 * session ([connected]), each message ([received]) and each close ([closed]); `framework-cube-remote-backend-javalin`
 * does it on Javalin.
 *
 * A socket's path carries only its session's route ([RemoteAppSecurity.routeOf]), which opens nothing: the socket
 * waits, holding no session, for its handshake, which proves the session with the whole id (its second half is the
 * host's signature of the first) and must come within [HANDSHAKE_TIMEOUT]. Then the dispatcher agrees the
 * connection's key, makes the session from the first message after the handshake — with what the client keeps and the
 * address it is at —, refuses a client of another version, and leaves a session that does not outlive its connection
 * the wait for its client when the socket closes ([RemoteApplicationSupport.GRACE_AFTER_DROP]). A session has one
 * connection: a new socket whose handshake proves the same id takes it over, and the one it replaces is closed with
 * [RemoteProtocol.CLOSE_SESSION_REPLACED].
 *
 * A route hands over the same [WebSocketConnection] for each callback of one socket: a connection is told apart from
 * another by identity.
 */
class RemoteDispatcher(private val registry: RemoteApplicationRegistry) {

    companion object {
        private val LOG = Log.getLogger("RemoteDispatcher")

        /** How long a socket may go without its handshake: then it is closed, and holds nothing more here. */
        val HANDSHAKE_TIMEOUT: Duration = 10.seconds

        private val GSON: Gson = GsonBuilder()
            .serializeNulls()
            .setObjectToNumberStrategy(ToNumberPolicy.DOUBLE)
            .create()

        private val REQUEST_TYPE = object : TypeToken<Map<String, Any?>>() {}

        /**
         * Whether the error is the connection's: the socket's input or output failing (`IOException` — a closed
         * channel, a broken pipe, a reset), alone or as the cause of another. The client went away, or the network
         * dropped it: routine, and nothing failed in the session. The host's own wrapper ([ResponseNotSent]) is not one;
         * its cause may be.
         */
        fun isDisconnection(error: Throwable?): Boolean {
            var e = error
            var depth = 0
            while (e != null && depth++ < 16) {
                if (e is IOException && e !is ResponseNotSent) return true
                e = e.cause
            }
            return false
        }

        private fun firstLine(text: String?): String {
            val line = text?.lineSequence()?.firstOrNull() ?: return ""
            return if (line.length > 200) line.substring(0, 200) + "…" else line
        }
    }

    /** The sessions' endpoints, by route: one is made only by a handshake that proved its session's id. */
    private val endpoints = ConcurrentHashMap<String, Endpoint>()

    /** A socket that has not sent its handshake yet: its route, and the close that comes if the handshake does not. */
    private class Waiting(val route: String, val timeout: Registration)

    /** The sockets waiting for their handshake, by connection (told apart by identity). */
    private val waiting: MutableMap<WebSocketConnection, Waiting> = Collections.synchronizedMap(IdentityHashMap())

    /**
     * A socket opened on [route], the route of the session its handshake will prove: it waits for that handshake,
     * holding no session, at most [HANDSHAKE_TIMEOUT]. One whose route is no route's shape is closed with
     * [RemoteProtocol.CLOSE_SESSION_INVALID].
     */
    fun connected(route: String, connection: WebSocketConnection) {
        if (!RemoteAppSecurity.isRoute(route)) {
            LOG.warn("WebSocket connection rejected: its path carries no session route")
            closeQuietly(connection, RemoteProtocol.CLOSE_SESSION_INVALID, "reload_required")
            return
        }
        waiting[connection] = Waiting(route, closeUnlessHandshaken(connection))
        LOG.debug(
            "WebSocket connection opened for session {}: waiting for its handshake", RemoteAppSecurity.logName(route),
        )
    }

    /** The close of [connection] if no handshake comes in time; none while the registry is not started. */
    private fun closeUnlessHandshaken(connection: WebSocketConnection): Registration {
        val scheduler = try {
            registry.scheduler()
        } catch (_: IllegalStateException) {
            return Registration.noop()
        }
        return scheduler.schedule({
            if (waiting.remove(connection) != null) {
                LOG.debug("WebSocket closed: no handshake in {}", HANDSHAKE_TIMEOUT)
                closeQuietly(connection, RemoteProtocol.CLOSE_POLICY_VIOLATION, "handshake_timeout")
            }
        }, HANDSHAKE_TIMEOUT)
    }

    /**
     * The first message of a socket that is waiting: the handshake that proves its session, which takes the session's
     * endpoint over and is then carried out there. Anything else is refused, and the socket closed: a message before
     * the handshake, or a handshake of another version, as a client this host cannot talk to; an id that is not the
     * host's, or not of the socket's route, with [RemoteProtocol.CLOSE_SESSION_INVALID]. A message the protocol does
     * not know is discarded, and the socket goes on waiting.
     */
    private fun firstMessage(waits: Waiting, connection: WebSocketConnection, text: String) {
        val started = System.nanoTime()
        val request = parse(waits.route, text)
        if (request == null) {
            registry.messageHandled(System.nanoTime() - started, true)
            return
        }
        val version = RemoteProtocol.versionOf(request["protocol"])
        if (!RemoteProtocol.isHandshake(request) || version == null || version !in RemoteProtocol.SUPPORTED) {
            // the socket is closed, and goes on waiting until its close comes: it takes nothing meanwhile
            LOG.warn("WebSocket refused: protocol {} for session {}", version, RemoteAppSecurity.logName(waits.route))
            refuse(connection, request)
            registry.messageHandled(System.nanoTime() - started, true)
            return
        }
        if (waiting.remove(connection) == null) return // closed, or timed out, meanwhile
        waits.timeout.remove()
        val appId = RemoteProtocol.sessionIdOf(request)
        if (appId == null || waits.route != RemoteAppSecurity.routeOf(appId) || !registry.security.isSessionId(appId)) {
            LOG.warn("WebSocket refused: its handshake proves no session of its route")
            closeQuietly(connection, RemoteProtocol.CLOSE_SESSION_INVALID, "reload_required")
            registry.messageHandled(System.nanoTime() - started, true)
            return
        }
        // The connection takes the session's endpoint over in the same step that finds it: a close of the previous
        // connection, coming at the same time, then sees it superseded and leaves the endpoint in place
        var replaced: WebSocketConnection? = null
        val endpoint = endpoints.compute(waits.route) { route, current ->
            (current ?: Endpoint(route, appId)).also { replaced = it.takeOver(connection) }
        }!!
        endpoint.letGoOf(replaced)
        LOG.debug("WebSocket connection established for session: {}", RemoteAppSecurity.logName(appId))
        endpoint.onRequest(connection, request, started)
    }

    /** A message came on [connection], a socket of [route]. */
    fun received(route: String, connection: WebSocketConnection, text: String) {
        val waits = waiting[connection]
        if (waits != null) {
            firstMessage(waits, connection, text)
            return
        }
        endpoints[route]?.onMessage(connection, text)
    }

    /**
     * A binary frame came on [connection], a socket of [route]: a piece of a file the session asked its client for
     * (`"fileRequests"`). One before the connection's handshake, or on a connection replaced, is dropped.
     */
    fun receivedBinary(route: String, connection: WebSocketConnection, frame: ByteBuffer) {
        endpoints[route]?.onBinary(connection, frame)
    }

    /** The socket [connection], of [route], closed. */
    fun closed(route: String, connection: WebSocketConnection) {
        val waits = waiting.remove(connection)
        if (waits != null) {
            waits.timeout.remove()
            return
        }
        endpoints[route]?.onClose(connection)
    }

    // :: One session's endpoint

    private inner class Endpoint(private val route: String, private val appId: String) {

        /** The connection the session is on: set when a connection takes the endpoint over, cleared when it closes. */
        private var connection: WebSocketConnection? = null

        /** The key the current connection agreed on; `null` until its handshake. */
        private var agreed: RemoteDataSecurity.Agreed? = null

        /** The current connection's handshake, which a session made from the message after it reads. */
        private var handshake: Map<String, Any?>? = null

        /** Whether the first message after the handshake (with what the client keeps) is still to come. */
        private var bootstrapDue = false

        /**
         * The connection becomes the session's: until its handshake it has no key. In one step with the handshake's
         * check (and with the attach of a session made from the first message); a handshake of a session that exists
         * asks again once it holds the session's lock ([RemoteApplicationSupport.acceptHandshake]). So a handshake of
         * the connection replaced, still under way, never puts its key or its socket in place of this one's.
         *
         * @return the connection it replaced, or `null`
         */
        @Synchronized
        fun takeOver(taking: WebSocketConnection): WebSocketConnection? {
            val previous = connection
            connection = taking
            agreed = null
            handshake = null
            bootstrapDue = false
            return previous
        }

        @Synchronized
        private fun isCurrent(candidate: WebSocketConnection): Boolean = connection === candidate

        /**
         * The session lets go of the connection a newer one replaced, which is closed with
         * [RemoteProtocol.CLOSE_SESSION_REPLACED]: a page still open on it (a duplicated tab) stops and tells its user,
         * and does not reconnect, which would take the session back from the other.
         */
        fun letGoOf(replaced: WebSocketConnection?) {
            if (replaced == null) return
            registry.get(appId)?.remote?.detach(replaced)
            closeQuietly(replaced, RemoteProtocol.CLOSE_SESSION_REPLACED, "session_replaced")
        }

        /**
         * Handles one message of [from], and counts it ([RemoteApplicationRegistry.messageHandled]): failed when it was
         * not carried out — unreadable, refused (no handshake, a protocol or key the host does not take), no room for
         * its session, or an error while answering it. A connection that dropped or was replaced meanwhile is routine.
         */
        fun onBinary(from: WebSocketConnection, frame: ByteBuffer) {
            if (!hasHandshake(from)) return
            registry.get(appId)?.takeIf { it.remote.isAttached(from) }?.remote?.receiveFile(frame)
        }

        fun onMessage(from: WebSocketConnection, text: String) {
            if (!isCurrent(from)) return // a connection a newer one replaced
            val started = System.nanoTime()
            val request = parse(route, text)
            if (request == null) {
                registry.messageHandled(System.nanoTime() - started, true)
                return
            }
            onRequest(from, request, started)
        }

        /**
         * A message read: every message counts, the handshake and the ones refused or failed too — one not carried
         * out is a failure, a client that drops while it is answered is not.
         */
        fun onRequest(from: WebSocketConnection, request: Map<String, Any?>, started: Long) {
            var failed = true
            try {
                failed = !if (RemoteProtocol.isHandshake(request)) handshake(from, request) else deliver(from, request)
            } catch (e: Exception) {
                if (isDisconnection(e)) {
                    LOG.debug("Session {}: the client dropped while it was answered", RemoteAppSecurity.logName(appId))
                    failed = false
                } else {
                    LOG.error("Unexpected error in WebSocket message handler", e)
                }
            } finally {
                registry.messageHandled(System.nanoTime() - started, failed)
            }
        }

        /**
         * The first message of a connection: `{"requestId": <last answered>, "protocol": 3, "appId": "<session id>",
         * "clientKey": "<P-256 key>"}`. The answer carries the host's key and version; both ends derive the
         * connection's key. A session that already started also answers with the address and every view; one not made
         * yet is made from the message after it.
         *
         * @return `false` when the message could not be handled
         */
        private fun handshake(from: WebSocketConnection, request: Map<String, Any?>): Boolean {
            val version = RemoteProtocol.versionOf(request["protocol"])
            if (version == null || version !in RemoteProtocol.SUPPORTED) {
                LOG.warn(
                    "Session {}: a client of protocol {} (this host speaks {})",
                    RemoteAppSecurity.logName(appId), version, RemoteProtocol.SUPPORTED,
                )
                refuse(from, request)
                return false
            }
            if (appId != RemoteProtocol.sessionIdOf(request)) {
                // a handshake again on the same socket proves its session again: the same one
                LOG.warn(
                    "WebSocket refused: a handshake of another session on the socket of {}",
                    RemoteAppSecurity.logName(appId),
                )
                closeQuietly(from, RemoteProtocol.CLOSE_SESSION_INVALID, "reload_required")
                return false
            }

            val key = try {
                RemoteDataSecurity.agree(appId, request["clientKey"] as String)
            } catch (invalid: IllegalArgumentException) {
                LOG.warn("Session {}: the handshake brought a key the host cannot read ({})", RemoteAppSecurity.logName(appId), invalid.message)
                // nothing more is ciphered with the key of the connection before: unless a newer connection took the
                // session over meanwhile, and agreed on its own
                synchronized(this) {
                    if (isCurrent(from)) registry.get(appId)?.remote?.dataSecurity?.useKey(null)
                }
                closeQuietly(from, RemoteProtocol.CLOSE_SESSION_INVALID, "reload_required")
                return false
            }

            val existing = synchronized(this) {
                // a connection a newer one replaced while this handshake was under way: its key and its socket stay
                // out — the newer connection's handshake agrees on its own
                if (!isCurrent(from)) return true
                agreed = key
                handshake = request
                bootstrapDue = true
                registry.get(appId)
            }
            if (existing != null) {
                existing.remote.extendLife()
                // The session's lock is waited for out of the connection's: a write of the session that fails on the
                // socket a takeover just closed may be told that close on its own thread, and the close takes the
                // connection's lock. Whether the connection is still the session's is asked once that lock is held:
                // a takeover before it leaves the session as it was, and one after it ends with the newer
                // connection's handshake, which waits for the same lock, attaching its own connection
                when (val taken = existing.remote.acceptHandshake(from, key, request) { isCurrent(from) }) {
                    is RemoteApplicationSupport.HandshakeAnswer -> {
                        taken.send()
                        // its client is here again: with several instances, the others let go of their copy
                        registry.arrived(appId)
                        return true
                    }
                    // the newer connection's handshake answers its client
                    HandshakeRefused.Superseded -> return true
                    // let go of while this connection was coming: made anew from the next message
                    HandshakeRefused.Claimed -> registry.forgetClaimed(existing)
                }
            }
            // no session yet: it starts with the next message, which brings what the client keeps
            val answer = LinkedHashMap<String, Any?>()
            // a new page starts its count again, whatever it sent; another, the last request it saw answered
            answer["requestId"] = if (RemoteProtocol.isNewPage(request)) RemoteProtocol.NEW_PAGE else RemoteProtocol.answeredIdOf(request) ?: 0L
            answer["serverKey"] = key.serverKey
            answer["protocol"] = RemoteProtocol.VERSION
            from.sendText(GSON.toJson(answer))
            return true
        }

        /** Whether the message is the first after its connection's handshake: asked once. */
        @Synchronized
        private fun takeBootstrap(): Boolean = bootstrapDue.also { bootstrapDue = false }

        @Synchronized
        private fun hasHandshake(from: WebSocketConnection): Boolean = isCurrent(from) && agreed != null

        /**
         * A message after the handshake: to the session, made now from it if this host has none — with the
         * connection's key, what the client keeps (when the message is the first after the handshake; otherwise what
         * it keeps comes with its next one) and the address it is at.
         *
         * @return `false` when the message could not be handled
         */
        private fun deliver(from: WebSocketConnection, request: Map<String, Any?>): Boolean {
            if (!hasHandshake(from)) {
                // a connection that has not said who it is: it makes no session, and goes nowhere
                refuse(from, request)
                return false
            }
            val bootstrap = takeBootstrap()
            val existing = registry.get(appId)
            // the session on this connection; or one to attach it to: made now, or here already when its handshake was
            // answered with none (another instance had it, or it was being let go of)
            val app = existing?.takeIf { it.remote.isAttached(from) } ?: try {
                make(from, request, bootstrap) ?: return true
            } catch (full: CapacityExceededException) {
                // the host has its most sessions alive, or the address its share: the client connects again later
                LOG.warn("Session {} not made: {}", RemoteAppSecurity.logName(appId), full.message)
                closeQuietly(from, RemoteProtocol.CLOSE_CAPACITY_EXCEEDED, "capacity_exceeded")
                return false
            } catch (notMade: RuntimeException) {
                // the application itself could not be made: its page connects again to make it
                LOG.error("Making session {}", RemoteAppSecurity.logName(appId), notMade)
                closeAsNotMade(from)
                return false
            }
            app.remote.extendLife()
            try {
                app.remote.receive(from, request)
            } catch (processingError: Exception) {
                if (registry.get(appId) == null) {
                    // a session that could not start was let go of: its connection closes, and the page connects again
                    // with the same id, as after any drop — the message after its next handshake makes the session, with what the page
                    // keeps and the address it is at. Before the test of a drop: a failure of the server's own sockets
                    // (a database down) would pass for one
                    app.alertUnexpectedError(LOG, "Could not start the session", processingError)
                    closeAsNotMade(from)
                    return false
                }
                if (isDisconnection(processingError)) {
                    // the client went away under the answer: its next connection gets every view again
                    LOG.debug("Session {}: the client dropped while it was answered", RemoteAppSecurity.logName(appId))
                    return true
                }
                app.alertUnexpectedError(LOG, "Could not process the request", processingError)
                return false
            }
            return true
        }

        /**
         * The session of [request], made now if this host has none, attached to [from] with its key; `null` when [from]
         * was replaced meanwhile. One let go of while it was found ([RemoteApplicationSupport.claimIfIdle]) leaves the
         * registry, and the session is made anew.
         */
        private fun make(from: WebSocketConnection, request: Map<String, Any?>, bootstrap: Boolean): RemoteApplication? {
            val key: RemoteDataSecurity.Agreed
            val handshakeMessage: Map<String, Any?>
            synchronized(this) {
                key = agreed ?: return null
                handshakeMessage = handshake ?: return null
            }
            val creation = HashMap(request)
            (handshakeMessage["path"] as? String)?.let { creation.putIfAbsent("path", it) }
            repeat(2) {
                // a connection replaced, or closed, before the session is made makes none
                if (!isCurrent(from)) return null
                val app = registry.getOrCreate(appId, creation, from.clientIp)
                synchronized(this) {
                    // in one step with a takeover: a connection that took the session over meanwhile goes through its
                    // own handshake, and the session made waits for it as one whose socket closed
                    if (!isCurrent(from)) {
                        if (!registry.keepsWithoutConnection(app)) app.remote.shortenLife()
                        return null
                    }
                    if (app.remote.begin(from, key, handshakeMessage, bootstrap)) return app
                }
                registry.forgetClaimed(app)
            }
            throw IllegalStateException("Session ${RemoteAppSecurity.logName(appId)} was let go of twice while it was made")
        }

        private fun closeAsNotMade(connection: WebSocketConnection) {
            LOG.warn("Session {} could not be made: its client connects again to make it", RemoteAppSecurity.logName(appId))
            closeQuietly(connection, RemoteProtocol.CLOSE_SESSION_NOT_MADE, "session_not_made")
        }

        fun onClose(closing: WebSocketConnection) {
            // Leaves the endpoints only while this is still the session's connection, in one step with the check: a
            // reconnection taking the endpoint over at the same time is either before it (and the close is ignored)
            // or after it (and gets an endpoint of its own)
            var closedActive = false
            endpoints.computeIfPresent(route) { _, current ->
                synchronized(this) {
                    if (current !== this || !isCurrent(closing)) {
                        current
                    } else {
                        closedActive = true
                        connection = null
                        agreed = null
                        handshake = null
                        null
                    }
                }
            }
            if (!closedActive) {
                LOG.debug("Ignoring close for a superseded WebSocket of session: {}", RemoteAppSecurity.logName(appId))
                return
            }

            val app = registry.get(appId) ?: return
            // the application lets go of this connection only: one a reconnection attached meanwhile stays
            app.remote.detach(closing)
            // a session that does not outlive its connection waits a moment for its client, from the endpoint's last
            // one, even when that was not the one attached: the session may have been left on a socket that closed
            // before (its handshake was still running when this one took its place), or never have had one. The
            // cleanup releases it then, only if no open connection holds it, in one step with one attaching
            if (!registry.keepsWithoutConnection(app)) {
                app.remote.shortenLife()
                LOG.debug("Session {} without a connection: released unless its client comes back", RemoteAppSecurity.logName(appId))
            }
            LOG.debug("WebSocket connection closed for session: {}", RemoteAppSecurity.logName(appId))
        }
    }

    /**
     * The message as the protocol defines it ([RemoteProtocol.malformed]); anything else is the client's mistake,
     * discarded with one line in the log — not a failure of this host, and nothing the user did.
     */
    private fun parse(route: String, text: String): Map<String, Any?>? {
        val request: Map<String, Any?>? = try {
            GSON.fromJson(text, REQUEST_TYPE.type)
        } catch (parseError: RuntimeException) {
            return discarded(route, "not a JSON object: ${firstLine(parseError.message)}")
        }
        RemoteProtocol.malformed(request)?.let { return discarded(route, it) }
        return request
    }

    private fun discarded(route: String, why: String): Map<String, Any?>? {
        LOG.warn("Discarded a WebSocket message of session {}: {}", RemoteAppSecurity.logName(route), why)
        return null
    }

    /**
     * The answer to a client this host cannot talk to — a handshake of a version it does not speak, or any message
     * before an accepted handshake: the versions it speaks. Then its socket is closed.
     */
    private fun refuse(to: WebSocketConnection, request: Map<String, Any?>) {
        val answer = linkedMapOf(
            "requestId" to (RemoteProtocol.answeredIdOf(request) ?: 0L),
            "error" to RemoteProtocol.UNSUPPORTED,
            "protocols" to RemoteProtocol.SUPPORTED,
        )
        try {
            to.sendText(GSON.toJson(answer))
        } finally {
            closeQuietly(to, RemoteProtocol.CLOSE_UNSUPPORTED_PROTOCOL, "unsupported_protocol")
        }
    }

    private fun closeQuietly(connection: WebSocketConnection, code: Int, reason: String) {
        try {
            connection.close(code, reason)
        } catch (e: Exception) {
            LOG.debug("Closing a connection with {}: {}", code, e.message)
        }
    }
}
