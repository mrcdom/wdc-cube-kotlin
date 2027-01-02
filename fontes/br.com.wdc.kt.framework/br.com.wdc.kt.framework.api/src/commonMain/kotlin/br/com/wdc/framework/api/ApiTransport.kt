package br.com.wdc.framework.api

import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * What sends one HTTP request of an [HttpActionRunner]: each platform's own client (OkHttp on the JVM and Android,
 * `NSURLSession` on iOS, the browser's `fetch` on JS and Wasm). It only sends what it is given and answers what came:
 * the headers, the credentials and their renewal are the [SessionTransport]'s, the same on every platform. Every call
 * suspends while it waits for the network: no thread is blocked.
 */
interface ApiTransport {

    /**
     * Sends a request and suspends until the server answers, whatever the status.
     *
     * @param method `GET`, `POST`, `PUT`, `PATCH` or `DELETE`
     * @param path the path and the query string under the transport's server (`/api/products/7?x=1`)
     * @param headers every header to send, `Content-Type` included when there is a [body]
     * @param body the body, JSON in UTF-8; `null` for none
     * @throws Exception when the server could not be reached (connection refused, timeout)
     */
    suspend fun send(method: String, path: String, headers: Map<String, String>, body: ByteArray?): ApiAnswer

    /** A new random id, unguessable and unique across clients: what names a call, or a client. */
    @OptIn(ExperimentalUuidApi::class)
    fun newId(): String = Uuid.random().toString()
}
