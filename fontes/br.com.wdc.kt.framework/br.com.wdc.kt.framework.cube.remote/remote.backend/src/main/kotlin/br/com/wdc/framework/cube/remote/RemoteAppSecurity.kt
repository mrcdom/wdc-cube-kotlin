package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.codec.Base62
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The host's signatures: HMAC-SHA256 with a secret key that only the server holds. It signs what the client gets
 * back and must not forge — the session id ([newSessionId], checked by [isSessionId]) and the navigation addresses
 * ([signAddress], [verifyAddress]). Only the server signs and checks, so there is no key pair and nothing public.
 *
 * Each of the two is signed for a purpose of its own: HMAC-SHA256 of `<purpose>\n<text>`
 * (`session-id`, `address`), its first 16 bytes, in Base62. The signature of an address — which every client is handed
 * — is never the signature of a session id, so no address makes an id the host accepts.
 *
 * One per remote host, with the key it is given: several hosts in one process each sign with their own, and a test
 * makes the one it needs. Several instances behind one address need the same key: give each the same secret.
 */
class RemoteAppSecurity(secret: ByteArray) {

    companion object {
        private const val ALGORITHM = "HmacSHA256"

        /** Bytes of the random part of a session id. */
        private const val SESSION_ID_BYTES = 32

        /** What a session id's signature is for, and an address's: in front of what the key signs, with a newline. */
        private const val SESSION_ID_PURPOSE = "session-id"
        private const val ADDRESS_PURPOSE = "address"
        private const val DOWNLOAD_PURPOSE = "download"

        /** The bytes of the HMAC a signature keeps: 128 bits, as many as a forgery would have to guess. */
        private const val SIGNATURE_BYTES = 16

        /** The least a key holds, in bytes. */
        const val KEY_BYTES = 32

        private val random = SecureRandom()

        /** A random key, for a host that alone serves its clients: its sessions end with the process. */
        fun newKey(): ByteArray = ByteArray(KEY_BYTES).also(random::nextBytes)

        /**
         * How a session id appears in a log: the first characters of its random part. The id is what lets a socket
         * take the session, so it never goes to a log whole; this is enough to tell sessions apart.
         */
        fun logName(id: String): String = id.substringBefore('.').take(8) + "…"

        /** The most characters a route has: the Base62 of 32 bytes takes 43 at most. */
        private const val MAX_ROUTE_LENGTH = 64

        /**
         * The route of a session id: its random part, before the dot, which the socket's path and a download's
         * address carry and a proxy hashes to keep the session on one instance. It opens nothing: the session is
         * taken with the whole id, signature included, which the client sends in the handshake and no path carries.
         * `null` when the text is no session id's shape.
         */
        fun routeOf(sessionId: String?): String? {
            if (sessionId == null) return null
            val dot = sessionId.indexOf('.')
            if (dot <= 0 || dot != sessionId.lastIndexOf('.')) return null
            return sessionId.substring(0, dot).takeIf(::isRoute)
        }

        /** Whether [route] has a route's shape: Base62, not empty, at most [MAX_ROUTE_LENGTH] characters. */
        fun isRoute(route: String?): Boolean =
            route != null && route.isNotEmpty() && route.length <= MAX_ROUTE_LENGTH &&
                route.all { it in '0'..'9' || it in 'a'..'z' || it in 'A'..'Z' }
    }

    /**
     * The session id whose route is [route]: the host signs the route again. For a lookup only, by an address whose
     * own signature authorizes it (a download's); never to accept a client, which proves the session with the whole
     * id. It turns a route, which URLs and logs show, into the session's credential: what it returns must never reach
     * a client or a log. It is public only because a web server's adapter, in another module, finds the session of a
     * download by it (`DownloadController`, in `remote.backend.javalin`), and checks the download's own signature
     * before it serves anything.
     */
    fun sessionIdOfRoute(route: String?): String? =
        if (isRoute(route)) "$route.${signature(SESSION_ID_PURPOSE, route!!)}" else null

    private val key: SecretKeySpec

    init {
        require(secret.size >= KEY_BYTES) { "The signing key must have at least $KEY_BYTES bytes" }
        key = SecretKeySpec(secret.copyOf(), ALGORITHM)
    }

    /** The signature of the address [text], in Base62. It is no signature of a session id ([isSessionId]). */
    fun signAddress(text: String): String = signature(ADDRESS_PURPOSE, text)

    /** Whether [signature] is this host's signature of the address [text] ([signAddress]), compared in constant time. */
    fun verifyAddress(text: String, signature: String): Boolean = same(signAddress(text), signature)

    /**
     * The signature of a download's address: the session, the download's id in it and when the address expires (epoch
     * seconds). An address is good only for the session that offered it, and only until then.
     */
    fun signDownload(sessionId: String, downloadId: String, expiresAt: Long): String =
        signature(DOWNLOAD_PURPOSE, "$sessionId\n$downloadId\n$expiresAt")

    /** Whether [signature] is the signature of the download's address ([signDownload]), compared in constant time. */
    fun verifyDownload(sessionId: String, downloadId: String, expiresAt: Long, signature: String): Boolean =
        same(signDownload(sessionId, downloadId, expiresAt), signature)

    /** A new session id: a random part and its signature, `<random>.<signature>`, both Base62. */
    fun newSessionId(): String {
        val part = Base62.encodeToString(ByteArray(SESSION_ID_BYTES).also(random::nextBytes))
        return "$part.${signature(SESSION_ID_PURPOSE, part)}"
    }

    /** Whether [id] is a session id this host made ([newSessionId]). */
    fun isSessionId(id: String): Boolean {
        val parts = id.split('.')
        return parts.size == 2 && parts[0].isNotEmpty() && same(signature(SESSION_ID_PURPOSE, parts[0]), parts[1])
    }

    private fun signature(purpose: String, text: String): String =
        Base62.encodeToString(hmac("$purpose\n$text".toByteArray(StandardCharsets.UTF_8)).copyOf(SIGNATURE_BYTES))

    private fun same(expected: String, actual: String): Boolean =
        MessageDigest.isEqual(expected.toByteArray(StandardCharsets.UTF_8), actual.toByteArray(StandardCharsets.UTF_8))

    private fun hmac(data: ByteArray): ByteArray = Mac.getInstance(ALGORITHM).apply { init(key) }.doFinal(data)
}
