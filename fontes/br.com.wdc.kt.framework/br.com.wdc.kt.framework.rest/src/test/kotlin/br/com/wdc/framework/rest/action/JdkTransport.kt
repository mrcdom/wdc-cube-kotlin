package br.com.wdc.framework.rest.action

import br.com.wdc.framework.api.ApiAnswer
import br.com.wdc.framework.api.ApiTransport
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The client side of the tests over the JDK's HTTP client, to the server at [baseUrl]: it sends what the framework's
 * `SessionTransport` gives it, so the tests go over the wire every application's client goes over. It notes each
 * request it sends ([sent]), and makes its ids with [ids] when given one.
 */
class JdkTransport(private val baseUrl: String) : ApiTransport {

    private val http = HttpClient.newHttpClient()

    /** Each request it sent: its method, path and headers. */
    val sent = CopyOnWriteArrayList<Sent>()

    /** What makes its ids, for a test that sends the same call again; `null` for random ones. */
    @Volatile
    var ids: (() -> String)? = null

    /** One request as it was sent. */
    class Sent(val method: String, val path: String, val headers: Map<String, String>)

    override fun newId(): String = ids?.invoke() ?: super.newId()

    override suspend fun send(method: String, path: String, headers: Map<String, String>, body: ByteArray?): ApiAnswer {
        sent += Sent(method, path, headers)
        val builder = HttpRequest.newBuilder(URI(baseUrl + path))
        headers.forEach(builder::header)
        builder.method(method, body?.let(HttpRequest.BodyPublishers::ofByteArray) ?: HttpRequest.BodyPublishers.noBody())
        val response = http.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray())
        return ApiAnswer(response.statusCode(), response.body(), response.headers().map().mapValues { it.value.first() })
    }
}
