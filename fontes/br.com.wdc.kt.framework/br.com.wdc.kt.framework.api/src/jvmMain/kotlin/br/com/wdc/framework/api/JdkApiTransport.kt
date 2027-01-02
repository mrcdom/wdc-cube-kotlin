package br.com.wdc.framework.api

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * The [ApiTransport] of the JVM, over its own [HttpClient], in HTTP/1.1: what a desktop client, or a test that goes
 * over the wire, sends its actions with. No thread waits for the answer; a caller cancelled cancels the request. An
 * answer that does not start in 30 seconds, or does not end in 5 minutes, is a failure.
 */
open class JdkApiTransport internal constructor(base: URI, private val wholeAnswer: Duration) : ApiTransport {

    /** @param base the server, as in `http://localhost:8080`: the paths it is given come after it */
    constructor(base: URI) : this(base, WHOLE_ANSWER)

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
        val response = client.sendAsync(request.build(), HttpResponse.BodyHandlers.ofByteArray()).answer()
        return ApiAnswer(response.statusCode(), response.body(), response.headers().map().mapValues { it.value.first() })
    }

    /** The answer, once it came whole. Only an interrupting `cancel` closes the connection, which `await` does not ask. */
    private suspend fun <T> CompletableFuture<T>.answer(): T = suspendCancellableCoroutine { caller ->
        val request = this
        caller.invokeOnCancellation { request.cancel(true) }
        // the request's own timeout stops counting when the headers come: a body that stalls would never end
        request.copy().orTimeout(wholeAnswer.toMillis(), TimeUnit.MILLISECONDS).whenComplete { answer, failed ->
            when (val cause = (failed as? CompletionException)?.cause ?: failed) {
                null -> caller.resume(answer)
                is TimeoutException -> {
                    request.cancel(true)
                    caller.resumeWithException(HttpTimeoutException("The answer did not end in time"))
                }
                else -> caller.resumeWithException(cause)
            }
        }
    }

    private companion object {
        /** To connect, and for the answer to start. */
        val TIMEOUT: Duration = Duration.ofSeconds(30)
        val WHOLE_ANSWER: Duration = Duration.ofMinutes(5)
    }
}
