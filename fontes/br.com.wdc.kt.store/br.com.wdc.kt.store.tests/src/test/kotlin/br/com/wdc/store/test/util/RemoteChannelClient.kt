package br.com.wdc.store.test.util

import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.framework.cube.remote.RemoteDataSecurity
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CompletionStage
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * A remote client's side of the channel, as the bridges speak it, for tests that send the host what they choose: a
 * real WebSocket, the handshake (ECDH P-256, HKDF-SHA256, AES-256-GCM), and what the host sent — its answers in
 * order, and the views it showed.
 *
 * @param port the host's port
 * @param sessionId the session to talk to; a new one, signed by the host, by default
 */
class RemoteChannelClient(private val port: Int, val sessionId: String = RemoteAppSecurity.newSessionId()) : WebSocket.Listener {

    companion object {
        const val BROWSER = "7b32e816a191:0"
        private val RANDOM = SecureRandom()
    }

    private val received = LinkedBlockingQueue<String>()
    private val text = StringBuilder()

    /** The view instances the host sent a scope of, in the order they first appeared, minus the released ones. */
    val views = CopyOnWriteArrayList<String>()

    /** The fields the host sent, as `<vid>.<field>`: what a view has been given, whatever instance. */
    val fieldsSeen: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Completed with the close code when the socket closes. */
    val closed = CompletableFuture<Int>()

    private lateinit var key: SecretKeySpec

    val socket: WebSocket = HttpClient.newHttpClient().newWebSocketBuilder()
        .buildAsync(URI("ws://127.0.0.1:$port/dispatcher/$sessionId"), this).get(5, TimeUnit.SECONDS)

    override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
        text.append(data)
        if (last) {
            val message = text.toString()
            text.setLength(0)
            track(message)
            received += message
        }
        webSocket.request(1)
        return null
    }

    override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
        closed.complete(statusCode)
        return null
    }

    override fun onError(webSocket: WebSocket, error: Throwable) {
        closed.complete(-1)
    }

    private fun track(message: String) {
        val answer = try {
            JsonParser.parseString(message).asJsonObject
        } catch (_: Exception) {
            return
        }
        answer.getAsJsonArray("scopes")?.forEach { scope ->
            val id = scope.asJsonObject["id"]?.asString ?: return@forEach
            if (id !in views) views += id
            for (field in scope.asJsonObject.keySet()) fieldsSeen += id.substringBefore(':') + "." + field
        }
        answer.getAsJsonArray("releasedViews")?.forEach { views.remove(it.asString) }
    }

    fun send(message: String) {
        socket.sendText(message, true).get(5, TimeUnit.SECONDS)
    }

    /** The next message of the host, or `null` when none comes in [seconds]. */
    fun next(seconds: Long = 5): String? = received.poll(seconds, TimeUnit.SECONDS)

    /** Reads the host's messages until one carries [requestId]; `null` when it never comes. */
    fun answerTo(requestId: Long, seconds: Long = 10): JsonObject? {
        val until = System.currentTimeMillis() + seconds * 1000
        while (true) {
            val left = until - System.currentTimeMillis()
            if (left <= 0) return null
            val message = received.poll(left, TimeUnit.MILLISECONDS) ?: return null
            val answer = try {
                JsonParser.parseString(message).asJsonObject
            } catch (_: Exception) {
                continue
            }
            if (answer["requestId"]?.takeIf { it.isJsonPrimitive }?.asLong == requestId) return answer
        }
    }

    /**
     * The handshake every socket starts with: the client's key and version; the host's key comes in the answer, and
     * both derive the connection's key. [lastSeen] is the last request the client saw answered (`-1`: none).
     * [newPage] is what the handshake says of the page: `true` when none of its requests went out yet (the host counts
     * from the start), `false` when some did — a page that reconnects, even one that saw no answer —, and `null` to
     * leave the field out, as a client from before it existed does.
     */
    fun hello(lastSeen: Long = -1, newPage: Boolean? = lastSeen < 0): JsonObject {
        val pair: KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val clientKey = Base64.getEncoder().encodeToString(pair.public.encoded)
        val page = if (newPage == null) "" else ""","newPage":$newPage"""
        send("""{"requestId":$lastSeen,"ping":true,"clientKey":"$clientKey","protocol":1$page}""")
        while (true) {
            val message = next() ?: error("the host did not answer the handshake")
            val answer = JsonParser.parseString(message).asJsonObject
            val serverKey = answer["serverKey"]?.asString ?: continue
            val serverPublic = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(serverKey)))
            val shared = KeyAgreement.getInstance("ECDH").run {
                init(pair.private)
                doPhase(serverPublic, true)
                generateSecret()
            }
            fun hmac(k: ByteArray, d: ByteArray) = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(k, "HmacSHA256")) }.doFinal(d)
            val prk = hmac(sessionId.toByteArray(), shared)
            key = SecretKeySpec(hmac(prk, RemoteDataSecurity.INFO.toByteArray() + byteArrayOf(1)), "AES")
            return answer
        }
    }

    /** [text] ciphered with the connection's key, as a secret form value goes. */
    fun cipher(text: String): String {
        val iv = ByteArray(RemoteDataSecurity.IV_SIZE).also(RANDOM::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        return Base64.getEncoder().encodeToString(iv + cipher.doFinal(text.toByteArray()))
    }

    /** The first view of [vid] the host showed, waiting for it up to [seconds]; `null` when it never comes. */
    fun awaitView(vid: String, seconds: Long = 10): String? {
        val until = System.currentTimeMillis() + seconds * 1000
        while (System.currentTimeMillis() < until) {
            views.firstOrNull { it.startsWith("$vid:") }?.let { return it }
            Thread.sleep(10)
        }
        return null
    }

    /** Waits until the host sent [field] to a view of [vid]; `false` when it never comes. */
    fun awaitField(vid: String, field: String, seconds: Long = 10): Boolean {
        val until = System.currentTimeMillis() + seconds * 1000
        while (System.currentTimeMillis() < until) {
            if ("$vid.$field" in fieldsSeen) return true
            Thread.sleep(10)
        }
        return false
    }

    fun close() {
        socket.abort()
    }
}
