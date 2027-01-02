package br.com.wdc.store.api.client

import br.com.wdc.framework.api.ActionCall
import br.com.wdc.framework.api.HttpMethod
import br.com.wdc.framework.api.SessionTransport
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/**
 * What goes and comes back is the bytes as they are: a JSON body leaves as its UTF-8, and an answer of bytes (an
 * action whose answer is not JSON) comes back with every one of the 256 values, through a `fetch` that records what it
 * got and answers with all 256.
 */
class BinaryBodyTest {

    private val everyByte = ByteArray(256) { it.toByte() }

    @AfterTest
    fun restoreFetch() {
        js("if (globalThis.__savedFetch) { globalThis.fetch = globalThis.__savedFetch; globalThis.__savedFetch = undefined }")
    }

    /** A fetch that records the request and answers [status] with [body]. */
    private fun installFetch(status: Int, body: dynamic) {
        val answer: dynamic = js("({})")
        answer.status = status
        answer.body = body
        js("globalThis.__answer = answer")
        js(
            """
            globalThis.__savedFetch = globalThis.fetch;
            globalThis.fetch = function (url, init) {
                var b = init.body;
                globalThis.__request = {
                    method: init.method,
                    contentType: init.headers['Content-Type'],
                    body: b == null ? null : Array.from(new Uint8Array(b.buffer, b.byteOffset, b.byteLength))
                };
                return Promise.resolve(new Response(globalThis.__answer.body, { status: globalThis.__answer.status }));
            }
            """,
        )
    }

    @Test
    fun aJsonBody_goesAsItsUtf8() = runTest {
        installFetch(200, """{"success":true}""")
        val json = """{"name":"Café — 1€"}"""
        SessionTransport(JsHttpTransport("http://x")).send(
            ActionCall(HttpMethod.POST, "/api/orders", json, public = true, acceptsBytes = false),
        )

        assertEquals("POST", js("globalThis.__request.method"))
        assertEquals("application/json; charset=utf-8", js("globalThis.__request.contentType"))
        val sent = js("globalThis.__request.body").unsafeCast<Array<Int>>()
        assertContentEquals(json.encodeToByteArray(), ByteArray(sent.size) { sent[it].toByte() })
    }

    @Test
    fun anAnswerOfBytes_isReadAsItCame() = runTest {
        installFetch(200, js("new Uint8Array(256).map(function (_, i) { return i })"))
        val read = SessionTransport(JsHttpTransport("http://x"))
            .send(ActionCall(HttpMethod.GET, "/api/files/1", null, public = true, acceptsBytes = true)).body
        assertContentEquals(everyByte, read)
    }
}
