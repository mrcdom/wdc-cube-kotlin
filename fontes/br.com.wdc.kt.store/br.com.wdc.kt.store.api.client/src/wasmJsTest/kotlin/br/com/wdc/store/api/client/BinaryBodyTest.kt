package br.com.wdc.store.api.client

import br.com.wdc.framework.api.ActionCall
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.SessionTransport
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

@JsFun("""(status, text, everyByte) => {
    globalThis.__savedFetch = globalThis.fetch;
    globalThis.fetch = (url, init) => {
        const b = init.body;
        globalThis.__request = {
            method: init.method,
            contentType: init.headers['Content-Type'],
            body: b == null ? null : Array.from(new Uint8Array(b.buffer, b.byteOffset, b.byteLength)),
        };
        const answer = everyByte ? new Uint8Array(256).map((_, i) => i) : text;
        return Promise.resolve(new Response(answer, { status: status }));
    };
}""")
private external fun installFetch(status: Int, text: JsString, everyByte: Boolean)

@JsFun("() => { if (globalThis.__savedFetch) { globalThis.fetch = globalThis.__savedFetch; globalThis.__savedFetch = undefined; } }")
private external fun restoreFetch()

@JsFun("() => globalThis.__request.method")
private external fun requestMethod(): JsString

@JsFun("() => globalThis.__request.contentType")
private external fun requestContentType(): JsString

@JsFun("() => globalThis.__request.body.length")
private external fun requestBodySize(): Int

@JsFun("(i) => globalThis.__request.body[i]")
private external fun requestBodyAt(i: Int): Int

/**
 * What goes and comes back is the bytes as they are: a JSON body leaves as its UTF-8, and an answer of bytes (an
 * action whose answer is not JSON) comes back with every one of the 256 values, through a `fetch` that records what it
 * got and answers with all 256.
 */
class BinaryBodyTest {

    private val everyByte = ByteArray(256) { it.toByte() }

    @AfterTest
    fun tearDown() = restoreFetch()

    @Test
    fun aJsonBody_goesAsItsUtf8() = runTest {
        installFetch(200, """{"success":true}""".toJsString(), false)
        val json = """{"name":"Café — 1€"}"""
        SessionTransport(WasmHttpTransport("http://x")).send(
            ActionCall(HttpMethod.POST, "/api/orders", json, public = true, acceptsBytes = false),
        )

        assertEquals("POST", requestMethod().toString())
        assertEquals("application/json; charset=utf-8", requestContentType().toString())
        assertContentEquals(json.encodeToByteArray(), ByteArray(requestBodySize()) { requestBodyAt(it).toByte() })
    }

    @Test
    fun anAnswerOfBytes_isReadAsItCame() = runTest {
        installFetch(200, "".toJsString(), true)
        val read = SessionTransport(WasmHttpTransport("http://x"))
            .send(ActionCall(HttpMethod.GET, "/api/files/1", null, public = true, acceptsBytes = true)).body
        assertContentEquals(everyByte, read)
    }
}
