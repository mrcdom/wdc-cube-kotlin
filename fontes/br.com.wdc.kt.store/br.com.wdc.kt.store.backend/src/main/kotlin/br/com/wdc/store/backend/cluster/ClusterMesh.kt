package br.com.wdc.store.backend.cluster

import br.com.wdc.framework.commons.log.Log
import com.google.gson.Gson
import io.javalin.config.JavalinConfig
import io.micrometer.core.instrument.Metrics
import io.javalin.websocket.WsConnectContext
import io.javalin.websocket.WsContext
import io.javalin.websocket.WsMessageContext
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeoutException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The backend instances' own mesh: each instance keeps a WebSocket open to every other one ([start], with their
 * addresses) and sends on it what the others must know ([publish]: a type and an id); each receives, on the
 * connections the others open to it ([configure] adds the route, [PATH]), what they send ([on]).
 *
 * **Who may connect.** Both ends prove they hold [key] (derived from the configuration's secret, [ClusterKey]): the
 * receiving end sends a random challenge, the connecting end answers with an HMAC-SHA256 of it under the key and its
 * own challenge, the receiving end answers that one. Nothing is read, nor sent, before that. The messages themselves
 * travel as they are: between instances on another network than a private one, use `wss://`.
 *
 * **What may be missed.** A message published while the connection to a peer is down waits for it (the last 1000),
 * and the peer, when the connection comes back, also takes it as having missed something ([onMissed]) and drops
 * what it holds: a message lost on a connection that broke before anyone noticed costs nothing.
 * An address that turns out to be this same instance (one list for every instance, each in it) is left alone: an
 * instance knows itself by a challenge it issued coming back to it, not by the name the other end gives.
 *
 * **A connection that says nothing.** Either end gives a connection the handshake time to prove the key, and closes
 * it then: a peer that went silent holds no socket here, and no link waits on it forever.
 *
 * @param key the key every instance of the mesh shares
 * @param nodeId this instance's name in the mesh, new for each process
 * @param timing how soon a dropped connection is opened again, and how often the connections are pinged
 */
class ClusterMesh(
    private val key: ByteArray,
    val nodeId: String = UUID.randomUUID().toString(),
    private val timing: Timing = Timing(),
) : AutoCloseable {

    /**
     * A dropped connection is opened again after [firstRetry], doubling up to [maxRetry]; each connection is pinged
     * every [ping], and taken as dropped after three pings without an answer. A connection has [handshake], from
     * opening, until both ends proved the key — either end gives up on it then.
     */
    data class Timing(
        val firstRetry: Duration = Duration.ofSeconds(1),
        val maxRetry: Duration = Duration.ofSeconds(30),
        val ping: Duration = Duration.ofSeconds(20),
        val handshake: Duration = Duration.ofSeconds(10),
    )

    companion object {
        /** The route the other instances connect to. */
        const val PATH = "/cluster"

        /** The version of these messages. */
        const val PROTOCOL = 1

        /** The connection reached this same instance. */
        internal const val CLOSE_SELF = 4000

        /** The other end did not prove the key, or speaks another version. */
        internal const val CLOSE_REFUSED = 4003

        private const val MAX_PENDING = 1000
        private const val LABEL = "wdc-store/cluster/v1"

        private val LOG = Log.getLogger("ClusterMesh")
        private val RANDOM = SecureRandom()
        private val GSON = Gson()

        /** The WebSocket address of a peer: `ws://` or `wss://`, with [PATH] when it names no path. */
        internal fun peerUri(address: String): URI {
            val uri = URI(address.trim())
            require(uri.scheme == "ws" || uri.scheme == "wss") { "Not a ws:// or wss:// address: $address" }
            return if (uri.path.isNullOrEmpty() || uri.path == "/") uri.resolve(PATH) else uri
        }

        private fun random(): String = ByteArray(24).also(RANDOM::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }

        /** What a peer named itself, as it may go to a log: printable characters only, and not too long. */
        internal fun loggable(node: String): String {
            val printable = node.replace(Regex("[^\\x20-\\x7E]"), "?")
            return if (printable.length > 64) printable.substring(0, 64) + "..." else printable
        }

        @Suppress("UNCHECKED_CAST")
        private fun parse(text: String): Map<String, Any?> = GSON.fromJson(text, Map::class.java) as Map<String, Any?>
    }

    private val handlers = ConcurrentHashMap<String, CopyOnWriteArrayList<(String) -> Unit>>()
    private val missedHandlers = CopyOnWriteArrayList<() -> Unit>()

    /** The connections other instances opened to this one, by WebSocket session. */
    private val incoming = ConcurrentHashMap<String, Incoming>()

    /** The connections this instance opens to the others. */
    private val links = CopyOnWriteArrayList<PeerLink>()

    private val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()

    private val pinger: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("cluster-ping").factory())

    @Volatile
    private var closed = false

    // :: Use

    /** Calls [handler] with the id of each message of [type] another instance sends. */
    fun on(type: String, handler: (id: String) -> Unit) {
        handlers.computeIfAbsent(type) { CopyOnWriteArrayList() } += handler
    }

    /** Calls [handler] each time another instance connects: it may have published something while it could not. */
    fun onMissed(handler: () -> Unit) {
        missedHandlers += handler
    }

    /** Tells every other instance; one not connected now gets it when it is. */
    fun publish(type: String, id: String) {
        Metrics.counter("store.cluster.messages.sent", "type", type).increment()
        val text = GSON.toJson(mapOf("type" to type, "id" to id))
        for (link in links) link.send(text)
    }

    /** The other instances whose connection to this one proved the key. */
    val connectedPeers: Set<String> get() = incoming.values.mapNotNull { it.peer }.toSet()

    /** The connections from this instance that proved the key at both ends. */
    val readyLinks: Int get() = links.count { it.ready }

    // :: Life

    /** Adds the route other instances connect to. */
    fun configure(config: JavalinConfig) {
        config.routes.ws(PATH) { ws ->
            ws.onConnect { ctx -> accept(ctx) }
            ws.onMessage { ctx -> receive(ctx) }
            ws.onClose { ctx -> incoming.remove(ctx.sessionId())?.peer?.let { LOG.info("Peer {} disconnected", loggable(it)) } }
            ws.onError { ctx -> incoming.remove(ctx.sessionId()) }
        }
    }

    /** Opens, and keeps open, a connection to each of [peers] (`ws://host:port`; this instance among them is left alone). */
    fun start(peers: List<String>) {
        for (address in peers) {
            val link = PeerLink(peerUri(address))
            links += link
            link.start()
        }
        pinger.scheduleWithFixedDelay({ links.forEach { it.ping() } }, timing.ping.toMillis(), timing.ping.toMillis(), TimeUnit.MILLISECONDS)
        LOG.info("Cluster node {}: connecting to {}", nodeId, peers.joinToString(", "))
    }

    override fun close() {
        closed = true
        pinger.shutdownNow()
        links.forEach { it.stop() }
        links.clear()
        http.shutdownNow()
    }

    // :: Proofs

    private fun prove(role: String, challenge: String, node: String): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }
        val bytes = mac.doFinal("$LABEL\n$role\n$challenge\n$node".toByteArray(StandardCharsets.UTF_8))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun proven(proof: Any?, role: String, challenge: String, node: String): Boolean =
        proof is String && MessageDigest.isEqual(
            proof.toByteArray(StandardCharsets.UTF_8),
            prove(role, challenge, node).toByteArray(StandardCharsets.UTF_8),
        )

    // :: Connections from the others

    private class Incoming(val challenge: String) {
        @Volatile
        var peer: String? = null
    }

    private fun accept(ctx: WsConnectContext) {
        val challenge = random()
        val connection = Incoming(challenge)
        incoming[ctx.sessionId()] = connection
        ctx.send(GSON.toJson(mapOf("protocol" to PROTOCOL, "node" to nodeId, "challenge" to challenge)))
        // a connection that does not prove the key in time is closed: an unproven one holds a socket and nothing else
        try {
            pinger.schedule({
                if (connection.peer == null && incoming.remove(ctx.sessionId(), connection)) {
                    LOG.warn("Cluster connection closed: no proof of the key within {}", timing.handshake)
                    try {
                        ctx.closeSession(CLOSE_REFUSED, "refused")
                    } catch (_: Exception) {
                        // already gone
                    }
                }
            }, timing.handshake.toMillis(), TimeUnit.MILLISECONDS)
        } catch (_: RejectedExecutionException) {
            // the mesh is closing
        }
    }

    /** Whether [challenge] is one this instance sent to a connection made to it — a connection to itself. */
    private fun issuedHere(challenge: Any?): Boolean = challenge is String && incoming.values.any { it.challenge == challenge }

    private fun receive(ctx: WsMessageContext) {
        val connection = incoming[ctx.sessionId()] ?: return refuse(ctx, "unknown connection")
        val message = try {
            parse(ctx.message())
        } catch (_: Exception) {
            return refuse(ctx, "not JSON")
        }

        val peer = connection.peer
        if (peer == null) {
            // the first message proves the key; nothing else is read before it
            val node = message["node"] as? String ?: return refuse(ctx, "no node")
            if ((message["protocol"] as? Number)?.toInt() != PROTOCOL) return refuse(ctx, "protocol ${message["protocol"]}")
            if (node == nodeId) {
                ctx.closeSession(CLOSE_SELF, "self")
                return
            }
            if (!proven(message["proof"], "client", connection.challenge, node)) return refuse(ctx, "wrong proof from ${loggable(node)}")
            val theirs = message["challenge"] as? String ?: return refuse(ctx, "no challenge from ${loggable(node)}")
            connection.peer = node
            // while it could not reach this instance, it published nothing here: drop what may be stale before
            // answering, so that once the other end is ready, this one has already done it
            missedHandlers.forEach { runHandler("missed") { it() } }
            ctx.send(GSON.toJson(mapOf("proof" to prove("server", theirs, nodeId))))
            LOG.info("Peer {} connected", loggable(node))
            return
        }

        val type = message["type"] as? String ?: return
        val id = message["id"] as? String ?: return
        Metrics.counter("store.cluster.messages.received", "type", type).increment()
        handlers[type]?.forEach { runHandler(type) { it(id) } }
    }

    private fun refuse(ctx: WsContext, why: String) {
        LOG.warn("Cluster connection refused: {}", why)
        incoming.remove(ctx.sessionId())
        ctx.closeSession(CLOSE_REFUSED, "refused")
    }

    private inline fun runHandler(type: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            LOG.error("Handling cluster message {}", type, e)
        }
    }

    // :: Connections to the others

    /**
     * The connection to one peer, opened again (1 s, doubling up to 30 s) whenever it drops. Messages go out in order,
     * from one thread; until both ends proved the key they wait (the last [MAX_PENDING]).
     */
    private inner class PeerLink(private val uri: URI) {

        @Volatile
        var ready = false
            private set

        @Volatile
        private var current: Connection? = null

        @Volatile
        private var stopped = false

        private val pending = ArrayDeque<String>()
        private var loop: Thread? = null
        private val sender: ExecutorService = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("cluster-send").factory())

        fun start() {
            loop = Thread.ofVirtual().name("cluster-link").start(::run)
        }

        fun stop() {
            stopped = true
            // a publish from now on waits in pending, and goes nowhere
            synchronized(this) { ready = false }
            current?.socket?.abort()
            loop?.interrupt()
            sender.shutdownNow()
        }

        private fun run() {
            var delay = timing.firstRetry.toMillis()
            var failures = 0
            while (!closed && !stopped) {
                val connection = Connection()
                current = connection
                try {
                    http.newWebSocketBuilder().buildAsync(uri, connection).get(timing.handshake.toMillis(), TimeUnit.MILLISECONDS)
                    val code = endOf(connection)
                    // only what this end concluded from a challenge of its own: a close code proves nothing
                    if (connection.self) {
                        LOG.info("Cluster peer {} is this instance", uri)
                        return
                    }
                    if (code == CLOSE_REFUSED) LOG.warn("Cluster peer {} refused this instance: is the secret the same?", uri)
                    if (connection.wasReady) {
                        LOG.info("Cluster peer {} disconnected", uri)
                        delay = timing.firstRetry.toMillis()
                        failures = 0
                    }
                } catch (_: InterruptedException) {
                    return
                } catch (e: Exception) {
                    if (failures++ == 0) LOG.warn("Cluster peer {} not reachable, trying again: {}", uri, e.cause?.message ?: e.message)
                }
                synchronized(this) { ready = false }
                connection.socket?.abort()
                try {
                    Thread.sleep(delay)
                } catch (_: InterruptedException) {
                    return
                }
                delay = minOf(delay * 2, timing.maxRetry.toMillis())
            }
        }

        /**
         * How the connection ended. Until both ends proved the key it is given the handshake time: a peer that went
         * silent in the middle of the handshake sends no close, and its connection would otherwise wait forever.
         */
        private fun endOf(connection: Connection): Int {
            try {
                return connection.ended.get(timing.handshake.toMillis(), TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                if (!connection.wasReady) {
                    LOG.warn("Cluster peer {}: no handshake within {}", uri, timing.handshake)
                    connection.end(-1)
                    return -1
                }
                return connection.ended.get() // ready: the pings watch it from here
            }
        }

        fun send(message: String) {
            synchronized(this) {
                val connection = current
                val ws = connection?.socket
                if (!ready || connection == null || ws == null) {
                    pending.addLast(message)
                    if (pending.size > MAX_PENDING) pending.removeFirst()
                    return
                }
                submit { transmit(connection, ws, message) }
            }
        }

        /** Hands [task] to the sender; when the link is stopping, it has nowhere to go. */
        private fun submit(task: () -> Unit) {
            try {
                sender.execute(task)
            } catch (_: RejectedExecutionException) {
                // the link is stopping
            }
        }

        /** A send that fails ends the connection at once: the next messages wait for the new one. */
        private fun transmit(connection: Connection, ws: WebSocket, message: String) {
            try {
                ws.sendText(message, true).get(10, TimeUnit.SECONDS)
            } catch (e: Exception) {
                LOG.debug("Sending to cluster peer {}", uri, e)
                synchronized(this) { if (current === connection) ready = false }
                connection.end(-1)
            }
        }

        fun ping() {
            val connection = current ?: return
            val ws = connection.socket ?: return
            if (!ready) return
            if (System.currentTimeMillis() - connection.lastPong > 3 * timing.ping.toMillis()) {
                LOG.warn("Cluster peer {} stopped answering", uri)
                connection.end(-1)
                return
            }
            submit {
                try {
                    ws.sendPing(ByteBuffer.allocate(0)).get(10, TimeUnit.SECONDS)
                } catch (_: Exception) {
                    connection.end(-1)
                }
            }
        }

        /** One WebSocket to the peer, from opening to its end ([ended], with the close code; `-1` on failure). */
        private inner class Connection : WebSocket.Listener {
            val ended = CompletableFuture<Int>()
            val challenge = random()

            @Volatile
            var socket: WebSocket? = null

            @Volatile
            var lastPong = 0L

            @Volatile
            var wasReady = false

            /** This end found the peer to be this very instance: it carried a challenge this instance issued. */
            @Volatile
            var self = false

            private var serverNode = ""
            private val text = StringBuilder()

            fun end(code: Int) {
                ended.complete(code)
                socket?.abort()
            }

            override fun onOpen(webSocket: WebSocket) {
                socket = webSocket
                if (current !== this || stopped || closed) {
                    // it opened after its link gave up on it (the connect timed out) or stopped: nobody would close it
                    webSocket.abort()
                    return
                }
                webSocket.request(1)
            }

            override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
                text.append(data)
                if (last) {
                    val message = text.toString()
                    text.setLength(0)
                    try {
                        answer(webSocket, parse(message))
                    } catch (e: Exception) {
                        LOG.warn("Cluster peer {}: unreadable message", uri, e)
                        end(-1)
                    }
                }
                webSocket.request(1)
                return null
            }

            private fun answer(webSocket: WebSocket, message: Map<String, Any?>) {
                if (message["challenge"] != null) {
                    // the peer's challenge: prove the key, and challenge it in turn
                    serverNode = message["node"] as? String ?: ""
                    if (serverNode == nodeId) {
                        // the name proves nothing — before the proof anyone may claim it; the challenge does: only a
                        // connection to this very instance carries one it sent
                        self = issuedHere(message["challenge"])
                        return end(if (self) CLOSE_SELF else -1)
                    }
                    val theirs = message["challenge"] as? String ?: return end(-1)
                    val hello = mapOf(
                        "protocol" to PROTOCOL,
                        "node" to nodeId,
                        "proof" to prove("client", theirs, nodeId),
                        "challenge" to challenge,
                    )
                    submit { transmit(this, webSocket, GSON.toJson(hello)) }
                } else if (message["proof"] != null && !wasReady) {
                    if (!proven(message["proof"], "server", challenge, serverNode)) {
                        LOG.warn("Cluster peer {} did not prove the key", uri)
                        return end(CLOSE_REFUSED)
                    }
                    synchronized(this@PeerLink) {
                        if (current !== this) return
                        wasReady = true
                        lastPong = System.currentTimeMillis()
                        ready = true
                        while (pending.isNotEmpty()) {
                            val waiting = pending.removeFirst()
                            submit { transmit(this, webSocket, waiting) }
                        }
                    }
                    Metrics.counter("store.cluster.connections").increment()
                    LOG.info("Cluster peer {} connected ({})", uri, serverNode)
                }
            }

            override fun onPong(webSocket: WebSocket, message: ByteBuffer): CompletionStage<*>? {
                lastPong = System.currentTimeMillis()
                webSocket.request(1)
                return null
            }

            override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String?): CompletionStage<*>? {
                ended.complete(statusCode)
                return null
            }

            override fun onError(webSocket: WebSocket, error: Throwable) {
                ended.complete(-1)
            }
        }
    }
}
