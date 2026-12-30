package br.com.wdc.store.api.client

import br.com.wdc.framework.api.ApiAnswer
import br.com.wdc.framework.api.ApiTransport
import br.com.wdc.framework.domain.exception.BusinessException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The [ApiTransport] of the JVM and Android, to the server at `baseUrl`: OkHttp's asynchronous call, whose callback resumes the caller. No
 * thread of the caller waits on the network (on Android, not the main one either); cancelling the call cancels the
 * request.
 *
 * **A call goes once.** OkHttp would send a call again, on its own, when the connection it reused drops before the
 * response — but the server may have carried the call out. A call that got no response fails, and its caller knows it
 * may have been carried out. So that a connection is not reused after the server closed it for being idle (the case
 * that retry was for), the pool keeps one idle for less time than the server does.
 */
class OkHttpTransport(private val baseUrl: String) : ApiTransport {

    private companion object {
        /** How long an idle connection is kept: under a server's idle timeout (Jetty's default is 30 seconds). */
        const val IDLE_CONNECTION_SECONDS = 20L
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .connectionPool(ConnectionPool(5, IDLE_CONNECTION_SECONDS, TimeUnit.SECONDS))
        .build()

    override suspend fun send(method: String, path: String, headers: Map<String, String>, body: ByteArray?): ApiAnswer {
        val url = baseUrl + path
        val builder = Request.Builder().url(url)
        for ((name, value) in headers) {
            if (!name.equals("Content-Type", ignoreCase = true)) builder.header(name, value)
        }
        // the body carries the Content-Type
        builder.method(method, body?.toRequestBody(headers["Content-Type"]?.toMediaTypeOrNull()))
        val call = client.newCall(builder.build())

        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(BusinessException.wrap("Network error: $method $url", e))
                }

                override fun onResponse(call: Call, response: Response) {
                    val answer = try {
                        response.use { r -> ApiAnswer(r.code, r.body?.bytes() ?: ByteArray(0), r.headers.associate { it.first to it.second }) }
                    } catch (e: IOException) {
                        continuation.resumeWithException(BusinessException.wrap("Network error: $method $url", e))
                        return
                    }
                    continuation.resume(answer)
                }
            })
        }
    }
}
