package br.com.wdc.store.api.client

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiAnswer
import br.com.wdc.framework.api.ActionCall

/**
 * What every [HttpTransport] does the same way, whatever the platform: the headers (client, call id, the call's token)
 * and the answer of each action. A platform implements only [exchange]: send one request and wait for its answer
 * without blocking a thread.
 */
abstract class BaseHttpTransport(private val baseUrl: String) : HttpTransport {

    override val clientId: String = newId()

    /** An answer of the server: the status, the body as it came and the headers (any case). */
    class Answer(val status: Int, val body: ByteArray, val headers: Map<String, String> = emptyMap()) {
        val ok: Boolean get() = status in 200..299
        fun text(): String = body.decodeToString()
    }

    /**
     * Sends one request and suspends until the server answers, whatever the status. A failure to reach the server
     * (connection refused, timeout) throws.
     *
     * @param headers every header to send, `Content-Type` included when there is a [body]
     */
    protected abstract suspend fun exchange(method: String, url: String, headers: Map<String, String>, body: ByteArray?): Answer

    /**
     * Sends the action, with this client's id ([Api.CLIENT_ID_HEADER]) and, on a write, the call's id
     * ([ActionCall.requestId], [Api.REQUEST_ID_HEADER]), the call's token ([ActionCall.accessToken]), which the runner
     * leaves out of a public action, and [Api.PREFER_HEADER]: [Api.RESPOND_ASYNC] when the call
     * [prefers a task][ActionCall.prefersTask]. A copy the HTTP client sends by itself, when the connection drops, and
     * the call the runner sends again after a renewal keep the id: the server carries the write out once.
     */
    override suspend fun send(call: ActionCall): ApiAnswer {
        val body = call.body?.encodeToByteArray()
        val headers = LinkedHashMap<String, String>()
        headers[Api.CLIENT_ID_HEADER] = clientId
        if (call.method.isWrite) headers[Api.REQUEST_ID_HEADER] = call.requestId ?: newId()
        if (body != null) headers["Content-Type"] = JSON_CONTENT_TYPE
        call.accessToken?.let { headers["Authorization"] = "Bearer $it" }
        call.locale.language?.let { headers["Accept-Language"] = it }
        call.locale.timeZone?.let { headers[Api.TIME_ZONE_HEADER] = it }
        headers["Accept"] = if (call.acceptsBytes) OCTET_CONTENT_TYPE else JSON_CONTENT_TYPE
        if (call.prefersTask) headers[Api.PREFER_HEADER] = Api.RESPOND_ASYNC
        val answer = exchange(call.method.name, baseUrl + call.uri, headers, body)
        return ApiAnswer(answer.status, answer.body, answer.headers)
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
