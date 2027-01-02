package br.com.wdc.framework.rest.action

import br.com.wdc.framework.api.ApiAnswer
import br.com.wdc.framework.api.JdkApiTransport
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The client side of the tests: the framework's [JdkApiTransport] to the server at [baseUrl], over the wire as every
 * application's client goes. It notes each request it sends ([sent]), and makes its ids with [ids] when given one.
 */
class JdkTransport(baseUrl: String) : JdkApiTransport(URI(baseUrl)) {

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
        return super.send(method, path, headers, body)
    }
}
