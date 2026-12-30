package br.com.wdc.framework.cube.remote

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** A new P-256 public key, as a client sends it in its handshake (Base64 SubjectPublicKeyInfo). */
internal fun newClientKey(): String {
    val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    return Base64.getEncoder().encodeToString(pair.public.encoded)
}

/**
 * A socket held in process: what the host sends is recorded, in [sent] and in [queue] (for what a flush sends from
 * another thread), and so is how it closed it. While [failing], a send fails as one to a socket that went away does.
 *
 * @param also where else each message goes: the messages of several connections of one client, in one place
 */
internal class TestConnection(private val also: MutableCollection<String>? = null) : WebSocketConnection {
    val sent = CopyOnWriteArrayList<String>()
    val queue = LinkedBlockingQueue<String>()
    val closes = CopyOnWriteArrayList<Int>()

    @Volatile
    var failing = false

    /** The sends that failed while [failing]: the host tried to write, and the message did not go. */
    val failedSends = AtomicInteger()

    override fun sendText(text: String) {
        if (failing) {
            failedSends.incrementAndGet()
            throw IOException("Broken pipe")
        }
        sent += text
        queue += text
        also?.add(text)
    }

    override fun close(code: Int, reason: String) {
        closes += code
    }

    fun lastAnswer(): JsonObject = JsonParser.parseString(sent.last()).asJsonObject

    /** The next message, waiting up to [millis] for it; `null` if none came. */
    fun poll(millis: Long = 2_000): String? = queue.poll(millis, TimeUnit.MILLISECONDS)
}

/**
 * A client of session [appId] of [registry], through the host's [RemoteDispatcher], on connections held in process,
 * as a WebSocket route hands them over: each socket opened, each message sent as text and each close go the way a
 * socket's do. A session made before the handshake ([makeSession]) is one the host already has, as after a drop.
 */
internal class TestClient(
    val registry: RemoteApplicationRegistry,
    val appId: String = TEST_SECURITY.newSessionId(),
    val dispatcher: RemoteDispatcher = RemoteDispatcher(registry),
) {
    private companion object {
        val GSON: Gson = GsonBuilder().serializeNulls().create()
    }

    /** The route of the session: what the socket's path carries ([RemoteAppSecurity.routeOf]). */
    val route: String = RemoteAppSecurity.routeOf(appId) ?: appId

    /** The connection the client is on: the last one it opened. */
    lateinit var connection: WebSocketConnection
        private set

    /** Whether the last message this thread sent was carried out ([RemoteApplicationRegistry.onMessage]). */
    private val carriedOut = ThreadLocal<Boolean>()

    init {
        registry.onMessage { _, failed -> carriedOut.set(!failed) }
    }

    /** The session, once the host has it. */
    val app: RemoteApplication? get() = registry.get(appId)

    /** Makes the session now, before any handshake: one the host already has when the client connects. */
    fun makeSession(): RemoteApplication = registry.getOrCreate(appId, emptyMap())

    /**
     * Opens a socket of the session's route on [connection]: it waits for its handshake, which takes the session over
     * from the one before.
     */
    fun <C : WebSocketConnection> open(connection: C): C {
        dispatcher.connected(route, connection)
        this.connection = connection
        return connection
    }

    /** Opens a socket of the session on a new [TestConnection]. */
    fun open(also: MutableCollection<String>? = null): TestConnection = open(TestConnection(also))

    /**
     * The handshake on [on]: [clientKey], the session id it proves the session with ([sessionId], none if `null`) and
     * the version the client speaks ([protocol], none if `null`), with [requestId] the last request it saw answered,
     * and [newPage] when given.
     *
     * @return whether the dispatcher carried it out
     */
    fun hello(
        requestId: Double = 0.0,
        protocol: Any? = RemoteProtocol.VERSION,
        newPage: Boolean? = null,
        clientKey: String = newClientKey(),
        on: WebSocketConnection = connection,
        sessionId: String? = appId,
    ): Boolean {
        val request = linkedMapOf<String, Any?>("requestId" to requestId, "clientKey" to clientKey)
        if (sessionId != null) request["appId"] = sessionId
        if (protocol != null) request["protocol"] = protocol
        if (newPage != null) request["newPage"] = newPage
        return send(request, on)
    }

    /** Sends [request] as text on [on]; returns whether the dispatcher carried it out. */
    fun send(request: Map<String, Any?>, on: WebSocketConnection = connection): Boolean = sendText(GSON.toJson(request), on)

    /** Sends [text] on [on]; returns whether the dispatcher carried it out. */
    fun sendText(text: String, on: WebSocketConnection = connection): Boolean {
        carriedOut.remove()
        dispatcher.received(route, on, text)
        return carriedOut.get() ?: false
    }

    /** The socket [on] closed. */
    fun close(on: WebSocketConnection = connection) = dispatcher.closed(route, on)
}
