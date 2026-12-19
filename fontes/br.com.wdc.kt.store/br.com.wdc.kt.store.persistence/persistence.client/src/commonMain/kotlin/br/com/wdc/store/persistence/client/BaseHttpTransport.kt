package br.com.wdc.store.persistence.client

import br.com.wdc.framework.api.ApiAnswer
import br.com.wdc.framework.api.ApiCall

/**
 * What every [HttpTransport] does the same way, whatever the platform: the headers (client, call id, session token,
 * remote transaction), the renewal of the session when the server refuses its token, and reading each kind of answer. A
 * platform implements only [exchange]: send one request and wait for its answer without blocking a thread.
 */
abstract class BaseHttpTransport(private val baseUrl: String) : HttpTransport {

    override var accessTokenSupplier: (() -> String?)? = null
    override var refreshHandler: (suspend (staleToken: String) -> Boolean)? = null
    override var onAuthFailure: (() -> Unit)? = null
    override val clientId: String = newId()

    /** An answer of the server: the status, the body as it came and the headers (any case). */
    class Answer(val status: Int, val body: ByteArray, val headers: Map<String, String> = emptyMap()) {
        val ok: Boolean get() = status in 200..299
        fun text(): String = body.decodeToString()
    }

    /**
     * Sends one request and suspends until the server answers, whatever the status. A failure to reach the server
     * (connection refused, timeout) throws, with a message that does not start with "HTTP " ([isHttpAnswer]).
     *
     * @param headers every header to send, `Content-Type` included when there is a [body]
     */
    protected abstract suspend fun exchange(method: String, url: String, headers: Map<String, String>, body: ByteArray?): Answer

    override suspend fun postJson(path: String, body: String): String {
        val answer = session("POST", path, body.encodeToByteArray(), JSON_CONTENT_TYPE)
        return answer.textOrThrow()
    }

    override suspend fun postJsonNullable(path: String, body: String): String? {
        val answer = session("POST", path, body.encodeToByteArray(), JSON_CONTENT_TYPE)
        if (answer.status == 404) return null
        return answer.textOrThrow()
    }

    override suspend fun postJsonPublic(path: String, body: String): String =
        send("POST", path, body.encodeToByteArray(), JSON_CONTENT_TYPE, authorization = null, txId = null, requestId = newId()).textOrThrow()

    override suspend fun postJsonWithAuth(path: String, body: String, token: String): String =
        send("POST", path, body.encodeToByteArray(), JSON_CONTENT_TYPE, authorization = "Bearer $token", txId = null, requestId = newId()).textOrThrow()

    override suspend fun getJsonPublic(path: String): String =
        send("GET", path, null, null, authorization = null, txId = null, requestId = newId()).textOrThrow()

    override suspend fun send(call: ApiCall): ApiAnswer {
        val method = call.method.name
        val bytes = call.body?.encodeToByteArray()
        val contentType = if (bytes != null) JSON_CONTENT_TYPE else null
        val accept = if (call.acceptsBytes) OCTET_CONTENT_TYPE else JSON_CONTENT_TYPE
        val answer = if (call.public) {
            send(method, call.uri, bytes, contentType, authorization = null, txId = null, requestId = newId(), accept = accept)
        } else {
            session(method, call.uri, bytes, contentType, accept)
        }
        return ApiAnswer(answer.status, answer.body, answer.headers)
    }

    override suspend fun getBytes(path: String): ByteArray? {
        val answer = session("GET", path, null, null)
        // 204 = no content ("no image"); 404 = not found, an error like the others
        if (answer.status == 204) return null
        if (!answer.ok) throw httpFailure(answer.status)
        return answer.body
    }

    override suspend fun putBytes(path: String, data: ByteArray): Boolean {
        val answer = session("PUT", path, data, OCTET_CONTENT_TYPE)
        if (!answer.ok) throw httpFailure(answer.status)
        val text = answer.text()
        return text.contains("\"success\":true") || text.contains("\"success\": true")
    }

    /**
     * A call with the session: its token and the current remote transaction. If the server refuses the token (401),
     * the session is renewed through [refreshHandler] and the call repeated **once**, with the new token; if it cannot
     * be renewed, [onAuthFailure] is told and the refusal goes back to the caller.
     *
     * The call has one id ([REQUEST_HEADER]), the same when it is repeated with the new token: it is one call, which
     * the server carries out once.
     */
    private suspend fun session(method: String, path: String, body: ByteArray?, contentType: String?, accept: String? = null): Answer {
        val txId = currentTxId()
        val token = accessTokenSupplier?.invoke()
        val requestId = newId()
        val first = send(method, path, body, contentType, token?.let { "Bearer $it" }, txId, requestId, accept)
        if (first.status != 401 || token == null) return first

        if (refreshHandler?.invoke(token) != true) {
            onAuthFailure?.invoke()
            return first
        }
        val renewed = accessTokenSupplier?.invoke()
        return send(method, path, body, contentType, renewed?.let { "Bearer $it" }, txId, requestId, accept)
    }

    private suspend fun send(
        method: String,
        path: String,
        body: ByteArray?,
        contentType: String?,
        authorization: String?,
        txId: String?,
        requestId: String,
        accept: String? = null,
    ): Answer {
        val headers = LinkedHashMap<String, String>()
        headers[CLIENT_HEADER] = clientId
        headers[REQUEST_HEADER] = requestId
        if (contentType != null && body != null) headers["Content-Type"] = contentType
        if (authorization != null) headers["Authorization"] = authorization
        if (txId != null) headers[TX_HEADER] = txId
        if (accept != null) headers["Accept"] = accept
        return exchange(method, baseUrl + path, headers, body)
    }

    private fun Answer.textOrThrow(): String {
        val text = text()
        if (!ok) throw httpFailure(status, text)
        return text
    }

    companion object {
        /**
         * The headers of an answer written one per line, `name: value` (how the browser's `fetch` gives them to the
         * JS and Wasm transports). A value cannot hold a line break, so the lines split them apart.
         */
        fun headersOfLines(lines: String): Map<String, String> = buildMap {
            for (line in lines.split('\n')) {
                val colon = line.indexOf(':')
                if (colon > 0) put(line.substring(0, colon).trim(), line.substring(colon + 1).trim())
            }
        }

        const val JSON_CONTENT_TYPE = "application/json; charset=utf-8"
        const val OCTET_CONTENT_TYPE = "application/octet-stream"
    }
}
