package br.com.wdc.framework.api

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlinx.coroutines.future.await

/**
 * The [ApiTransport] of the JVM, over its own [HttpClient], in HTTP/1.1: what a desktop client, or a test that goes
 * over the wire, sends its actions with. No thread waits for the answer; a caller cancelled cancels the request.
 *
 * @param base the server, as in `http://localhost:8080`: the paths it is given come after it
 */
open class JdkApiTransport(base: URI) : ApiTransport {

    private val base = base.toString().removeSuffix("/")

    private val client = HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(TIMEOUT)
        .build()

    override suspend fun send(method: String, path: String, headers: Map<String, String>, body: ByteArray?): ApiAnswer {
        val request = HttpRequest.newBuilder(URI.create(base + path))
            .timeout(TIMEOUT)
            .method(method, body?.let(HttpRequest.BodyPublishers::ofByteArray) ?: HttpRequest.BodyPublishers.noBody())
        headers.forEach(request::header)
        val response = client.sendAsync(request.build(), HttpResponse.BodyHandlers.ofByteArray()).await()
        return ApiAnswer(response.statusCode(), response.body(), response.headers().map().mapValues { it.value.first() })
    }

    private companion object {
        val TIMEOUT: Duration = Duration.ofSeconds(30)
    }
}
