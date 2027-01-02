package br.com.wdc.store.api.client

import br.com.wdc.framework.api.ApiAnswer
import br.com.wdc.framework.api.ApiTransport
import br.com.wdc.framework.domain.exception.BusinessException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.await
import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Int8Array
import kotlin.js.Promise

/**
 * The [ApiTransport] of Kotlin/JS, to the server at `baseUrl`: the browser's `fetch`, awaited without blocking the
 * page; cancelling the call aborts it.
 */
class JsHttpTransport(private val baseUrl: String) : ApiTransport {

    override suspend fun send(method: String, path: String, headers: Map<String, String>, body: ByteArray?): ApiAnswer {
        val url = baseUrl + path
        val init: dynamic = js("({})")
        init.method = method
        val headerObject: dynamic = js("({})")
        for ((name, value) in headers) headerObject[name] = value
        init.headers = headerObject
        // a ByteArray is an Int8Array in Kotlin/JS
        if (body != null) init.body = body.unsafeCast<Int8Array>()

        // cancelling the call aborts the request, the body's reading included
        val controller: dynamic = js("new AbortController()")
        init.signal = controller.signal
        try {
            val response: dynamic = try {
                fetch(url, init).await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // fetch rejects only when the server could not be reached; any status is an answer
                throw BusinessException("Network error: $method $url: ${e.message}")
            }
            val buffer = response.arrayBuffer().unsafeCast<Promise<ArrayBuffer>>().await()
            val headerLines: dynamic = js("(function (h) { var out = []; h.forEach(function (v, k) { out.push(k + ': ' + v); }); return out.join('\\n'); })")
            val headers = headersOfLines(headerLines(response.headers).unsafeCast<String>())
            return ApiAnswer(response.status.unsafeCast<Int>(), Int8Array(buffer).unsafeCast<ByteArray>(), headers)
        } catch (e: CancellationException) {
            controller.abort()
            throw e
        }
    }

    private fun fetch(url: String, init: dynamic): Promise<dynamic> =
        js("globalThis.fetch")(url, init).unsafeCast<Promise<dynamic>>()
}
