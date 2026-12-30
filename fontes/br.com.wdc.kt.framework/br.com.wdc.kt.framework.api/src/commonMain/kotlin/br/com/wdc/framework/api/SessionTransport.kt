package br.com.wdc.framework.api

import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.commons.serialization.JsonStreamReader

/**
 * The [ActionTransport] of an application: each call goes through an [ApiTransport] with the session's credentials.
 *
 * - A call that is not public carries the session's access token in `Authorization: Bearer`; one the server refuses as
 *   expired (`401 api.SESSION_EXPIRED`) asks the session to renew it, once, and goes again with the new one; refused
 *   again, or with no renewal, it is answered as it was.
 * - Every call carries the client's id ([Api.CLIENT_ID_HEADER]), the same for every call of the application, and its
 *   language (`Accept-Language`) and time zone ([Api.TIME_ZONE_HEADER]) when it tells them.
 * - A write carries a new [Api.REQUEST_ID_HEADER] — the same when it is sent again after a renewal, and when the HTTP
 *   client sends a copy by itself —, so the server carries it out once however many times it arrives.
 * - A call that [prefers a task][ActionCall.prefersTask] says so ([Api.PREFER_HEADER]: [Api.RESPOND_ASYNC]).
 */
class SessionTransport(
    private val http: ApiTransport,
    /** The application's session, asked at each call: its holder may make it after the transport. */
    private val session: () -> ApiSession = { ApiSession.ANONYMOUS },
    /** The client's id, the same for every call of the application: one of its own unless given. */
    val clientId: String = http.newId(),
    /** The language and time zone each call goes with, asked at each call. */
    private val locale: () -> ClientLocale = { ClientLocale.UNKNOWN },
) : ActionTransport {

    override suspend fun send(call: ActionCall): ApiAnswer {
        val body = call.body?.encodeToByteArray()
        val told = locale()
        val headers = LinkedHashMap<String, String>()
        headers[Api.CLIENT_ID_HEADER] = clientId
        if (call.method.isWrite) headers[Api.REQUEST_ID_HEADER] = http.newId()
        if (body != null) headers["Content-Type"] = JSON_CONTENT_TYPE
        val current = session()
        val token = if (call.public) null else current.accessToken
        val others = LinkedHashMap<String, String>()
        told.language?.let { others["Accept-Language"] = it }
        told.timeZone?.let { others[Api.TIME_ZONE_HEADER] = it }
        others["Accept"] = if (call.acceptsBytes) OCTET_CONTENT_TYPE else JSON_CONTENT_TYPE
        if (call.prefersTask) others[Api.PREFER_HEADER] = Api.RESPOND_ASYNC

        suspend fun sendWith(token: String?): ApiAnswer {
            val sent = LinkedHashMap(headers)
            token?.let { sent["Authorization"] = "Bearer $it" }
            sent.putAll(others)
            return http.send(call.method.name, call.uri, sent, body)
        }

        val answer = sendWith(token)
        if (token != null && answer.status == Api.Error.SESSION_EXPIRED.status && sessionExpired(answer) &&
            current.renew(token)
        ) {
            return sendWith(current.accessToken)
        }
        return answer
    }

    /** Whether the server refused the call for its token: a 401 whose body says `api.SESSION_EXPIRED`. */
    private fun sessionExpired(answer: ApiAnswer): Boolean = try {
        ApiErrorBody.read(JsonStreamReader(answer.text())).code == Api.Error.SESSION_EXPIRED.code
    } catch (e: RuntimeException) {
        false
    }

    companion object {
        /** The type of a JSON body, and of the answer a call that is not of bytes accepts. */
        const val JSON_CONTENT_TYPE = "application/json; charset=utf-8"

        /** The type of the answer a call of bytes accepts. */
        const val OCTET_CONTENT_TYPE = "application/octet-stream"
    }
}
