package br.com.wdc.framework.cube.remote

/**
 * The version of the remote protocol: the messages between the host and its clients (handshake, form data and events,
 * scopes, released views). It goes up only when the wire changes in a way an older side cannot read.
 *
 * The client sends its version in the handshake (`"protocol": 3`, with its `clientKey` and the session id it proves the
 * session with, `appId`: the socket's path carries only the id's route); the host answers with the version it speaks
 * (with its `serverKey`). The handshake may also say whether the page is a new one (`"newPage"`,
 * optional: a field added without a new version, since a side that does not know it loses nothing it had). A handshake
 * with a version the host does not speak — or with none — and any message before an accepted handshake are answered
 * with [UNSUPPORTED] and the versions the host speaks: `{"requestId": …, "error": "unsupported-protocol",
 * "protocols": [3]}`. The client then tells the user the page is out
 * of date. A message that is not one of the protocol's ([malformed]) is discarded. The shared conformance fixtures (`conformance/` of the remote framework) describe it message by message.
 */
object RemoteProtocol {

    /** The version this host speaks. */
    const val VERSION = 3

    /** The versions this host accepts in a handshake. */
    val SUPPORTED: List<Int> = listOf(VERSION)

    /** The `error` of the answer to a client whose version is not spoken here. */
    const val UNSUPPORTED = "unsupported-protocol"

    /**
     * The close code of a socket whose session the host does not accept (an id it did not make, or a handshake with a
     * key it cannot read): the page forgets its id and reloads once, to take a new one.
     */
    const val CLOSE_SESSION_INVALID = 4001

    /**
     * The close code of a socket whose client the host cannot talk to ([UNSUPPORTED], sent before it): the page is out
     * of date, and does not reconnect.
     */
    const val CLOSE_UNSUPPORTED_PROTOCOL = 4002

    /**
     * The close code of a socket that would make a session on a host that has its most alive
     * ([RemoteApplicationRegistry.maxSessions]): the client connects again later, as after any drop, waiting longer
     * each time.
     */
    const val CLOSE_CAPACITY_EXCEEDED = 4003

    /** The close code of a socket another one took the session from (a tab with the same id): its page stops. */
    const val CLOSE_SESSION_REPLACED = 4004

    /**
     * The close code of a session that could not be made (its first navigation failed): the client reconnects, as
     * after any drop, with the same id, and the message after its next handshake makes the session again, with what it
     * keeps.
     */
    const val CLOSE_SESSION_NOT_MADE = 1011

    /**
     * The close code of a socket the host does not take: one that sent no handshake within
     * [RemoteDispatcher.HANDSHAKE_TIMEOUT]. The client connects again, as after any drop.
     */
    const val CLOSE_POLICY_VIOLATION = 1008

    /** The largest request id: the largest integer every client represents exactly (a JavaScript number's). */
    const val MAX_REQUEST_ID = (1L shl 53) - 1

    /**
     * The `requestId` of the handshake of a page that saw no request answered. Such a page is a new one, which counts
     * its requests from the start, unless its handshake says otherwise (`"newPage": false`: it made requests on a
     * socket that dropped before any answer, and they may have run).
     */
    const val NEW_PAGE = -1L

    /**
     * The id of a request: a whole number from 0 to [MAX_REQUEST_ID]; anything else is no id (`null`). Rounding it
     * instead would take `1e20` for the largest id there is, after which every request of the session would be
     * discarded as a repeat.
     */
    fun requestIdOf(value: Any?): Long? {
        val d = (value as? Number)?.toDouble() ?: return null
        if (d < 0 || d > MAX_REQUEST_ID || d != Math.rint(d)) return null
        return d.toLong()
    }

    /** The version a handshake states: a whole number, or `null` when it states none this host could speak. */
    fun versionOf(value: Any?): Int? {
        val d = (value as? Number)?.toDouble() ?: return null
        if (d != Math.rint(d) || d < Int.MIN_VALUE || d > Int.MAX_VALUE) return null
        return d.toInt()
    }

    /**
     * The session id a handshake proves the session with (`"appId"`): the whole id, signature included, which no path
     * carries. `null` when it brings none.
     */
    fun sessionIdOf(handshake: Map<String, Any?>): String? = (handshake["appId"] as? String)?.takeIf { it.isNotBlank() }

    /** Whether [request] is a handshake: a message with a `clientKey`. */
    fun isHandshake(request: Map<String, Any?>): Boolean = (request["clientKey"] as? String)?.isNotBlank() == true

    /**
     * Whether the handshake [request] is of a page none of whose requests ran here: the session then counts requests
     * from the start again (a page that reloads keeps its session, which may have run the requests of the page before).
     *
     * The page says so itself, in `newPage`. Without that field — a client from before it existed — a handshake that
     * saw no request answered ([NEW_PAGE]) is taken for a new page; which is wrong for a page whose first requests ran
     * but whose socket dropped before any answer reached it: counted from the start, its requests, sent again, would
     * run again. With `newPage: false` the count is kept, and the answer tells that page the last request run.
     */
    fun isNewPage(request: Map<String, Any?>): Boolean {
        val stated = request["newPage"] as? Boolean
        return stated ?: ((request["requestId"] as? Number)?.toDouble() == NEW_PAGE.toDouble())
    }

    /** The id an answer to [request] carries, when it has one: its own, or [NEW_PAGE] for a new page's handshake. */
    fun answeredIdOf(request: Map<String, Any?>): Long? {
        val raw = request["requestId"]
        if ((raw as? Number)?.toDouble() == NEW_PAGE.toDouble()) return NEW_PAGE
        return requestIdOf(raw)
    }

    /**
     * Why [request] is not a message of the protocol, or `null` when it is one: a JSON object whose `requestId` is an
     * id ([requestIdOf]; [NEW_PAGE] in a handshake, a message with a `clientKey`), whose `event` is a list of strings,
     * whose `newPage` is a boolean and whose `clientKey` and `appId` are strings. Such a message is the client's
     * mistake: the host discards it with a line in the log — it is not a failure of the host, and nothing the user
     * did.
     */
    fun malformed(request: Map<String, Any?>?): String? {
        if (request == null) return "not a JSON object"
        if (request.containsKey("clientKey") && request["clientKey"] !is String) return "its clientKey is not a string"
        if (request.containsKey("appId") && request["appId"] !is String) return "its appId is not a string"
        val id = request["requestId"]
        val handshake = (request["clientKey"] as? String)?.isNotBlank() == true
        val newPage = handshake && (id as? Number)?.toDouble() == NEW_PAGE.toDouble()
        if (!newPage && requestIdOf(id) == null) return "its requestId is not a whole number from 0 to 2^53-1"
        val event = request["event"]
        if (event != null && (event !is List<*> || event.any { it !is String })) return "its event is not a list of strings"
        if (request.containsKey("newPage") && request["newPage"] !is Boolean) return "its newPage is not a boolean"
        return null
    }
}
