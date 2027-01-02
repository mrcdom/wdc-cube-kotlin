package br.com.wdc.framework.api

import br.com.wdc.framework.api.sample.CatalogQuery
import br.com.wdc.framework.api.sample.LogoQuery
import br.com.wdc.framework.api.sample.OrderQuery
import br.com.wdc.framework.api.sample.OrderStructs
import br.com.wdc.framework.api.sample.PlaceOrder
import br.com.wdc.framework.commons.locale.ClientLocale
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The session's credentials go with each call that is not public, and one refused as expired is renewed once
 * ([ApiSession.renew]); every call names its client, a write names itself, and the language and time zone go when
 * they are told.
 */
class SessionTransportTest {

    /** A session that renews to each token of [renewsTo] in turn, and then no more. */
    private class FakeSession(var token: String?, private val renewsTo: List<String>) : ApiSession {
        val refused = ArrayList<String>()
        override val accessToken: String? get() = token

        override suspend fun renew(refused: String): Boolean {
            this.refused += refused
            val next = renewsTo.getOrNull(this.refused.size - 1) ?: return false
            token = next
            return true
        }
    }

    /** One request as it was sent. */
    private class Sent(val method: String, val path: String, val headers: Map<String, String>, val body: ByteArray?)

    /**
     * Refuses every token but [good] on what is not public, as the server refuses an expired one; keeps the requests
     * it was sent. Its ids are numbered, so a test tells them apart.
     */
    private class Server(private val good: String = "new", private val refusal: ApiAnswer? = null) : ApiTransport {
        val sent = ArrayList<Sent>()
        private var ids = 0

        val tokens: List<String?> get() = sent.map { it.headers["Authorization"]?.removePrefix("Bearer ") }

        override fun newId(): String = "id-${++ids}"

        override suspend fun send(method: String, path: String, headers: Map<String, String>, body: ByteArray?): ApiAnswer {
            sent += Sent(method, path, headers, body)
            val token = headers["Authorization"]
            return when {
                path.startsWith("/api/catalog") -> ApiAnswer(200, "[]".encodeToByteArray())
                path.startsWith("/api/logo") -> ApiAnswer(200, byteArrayOf(1))
                token == "Bearer $good" && method == "POST" -> ApiAnswer(200, "7".encodeToByteArray())
                token == "Bearer $good" -> ApiAnswer(200, """{"customer":"ann","items":["ball"]}""".encodeToByteArray())
                else -> refusal ?: ApiAnswer(401, """{"code":"api.SESSION_EXPIRED"}""".encodeToByteArray())
            }
        }
    }

    private fun runner(server: Server, session: ApiSession, locale: ClientLocale = ClientLocale.UNKNOWN) =
        HttpActionRunner(server, session = { session }, locale = { locale })

    @Test
    fun aTokenRefusedAsExpired_isRenewedOnce_andTheCallGoesAgain() = runTest {
        val session = FakeSession("old", renewsTo = listOf("new"))
        val server = Server(good = "new")

        assertEquals("ann", runner(server, session).run(OrderQuery(7)).order.customer)
        assertEquals(listOf("old"), session.refused)
        assertEquals(listOf<String?>("old", "new"), server.tokens)
    }

    @Test
    fun aRenewedTokenRefusedAgain_isNotRenewedTwice() = runTest {
        val session = FakeSession("old", renewsTo = listOf("newer", "newest"))
        val server = Server(good = "newest")

        assertEquals(Api.Error.SESSION_EXPIRED, assertFailsWith<ApiException> { runner(server, session).run(OrderQuery(7)) }.error)
        assertEquals(listOf("old"), session.refused, "one renewal per call")
        assertEquals(listOf<String?>("old", "newer"), server.tokens)
    }

    @Test
    fun aSessionThatCannotRenew_letsTheRefusalThrough() = runTest {
        val session = FakeSession("old", renewsTo = emptyList())
        val server = Server(good = "new")

        assertEquals(Api.Error.SESSION_EXPIRED, assertFailsWith<ApiException> { runner(server, session).run(OrderQuery(7)) }.error)
        assertEquals(listOf<String?>("old"), server.tokens)
    }

    @Test
    fun withoutAToken_thereIsNothingToRenew() = runTest {
        val session = FakeSession(null, renewsTo = listOf("new"))
        val server = Server(good = "new")

        assertFailsWith<ApiException> { runner(server, session).run(OrderQuery(7)) }
        assertEquals(emptyList(), session.refused)
        assertFalse("Authorization" in server.sent.single().headers)
    }

    @Test
    fun a401WithoutTheCode_isNotRenewed() = runTest {
        // a proxy's or the pipeline's 401: no code says the token expired, so nothing is renewed
        val session = FakeSession("old", renewsTo = listOf("new"))
        val server = Server(refusal = ApiAnswer(401, "<html>Unauthorized</html>".encodeToByteArray()))

        assertEquals(Api.Error.SESSION_EXPIRED, assertFailsWith<ApiException> { runner(server, session).run(OrderQuery(7)) }.error)
        assertEquals(emptyList(), session.refused)
    }

    @Test
    fun aPublicAction_carriesNoToken() = runTest {
        val server = Server(good = "new")

        runner(server, FakeSession("new", renewsTo = emptyList())).run(CatalogQuery())
        assertNull(server.tokens.single())
    }

    @Test
    fun everyCall_namesTheClient_theSameEachTime_andAWriteNamesItself_theSameAfterARenewal() = runTest {
        val session = FakeSession("old", renewsTo = listOf("new"))
        val server = Server(good = "new")
        val runner = runner(server, session)

        assertEquals(7L, runner.run(PlaceOrder(OrderStructs.Order("ann", listOf("ball")))).orderId)
        runner.run(CatalogQuery())

        val (refused, again, read) = server.sent
        val client = refused.headers.getValue(Api.CLIENT_ID_HEADER)
        assertEquals(listOf(client, client, client), server.sent.map { it.headers[Api.CLIENT_ID_HEADER] }, "one client")
        val request = refused.headers.getValue(Api.REQUEST_ID_HEADER)
        assertNotEquals(client, request)
        assertEquals(request, again.headers[Api.REQUEST_ID_HEADER], "the write sent again is the same call")
        assertNull(read.headers[Api.REQUEST_ID_HEADER], "a read names no call")
    }

    @Test
    fun theHeaders_areTheWireOfAnAction() = runTest {
        val server = Server(good = "new")
        val told = ClientLocale("pt-BR", "America/Sao_Paulo")
        val runner = runner(server, FakeSession("new", renewsTo = emptyList()), told)

        runner.run(PlaceOrder(OrderStructs.Order("ann", listOf("ball"))))
        runner.run(LogoQuery())
        HttpActionRunner(server, session = { ApiSession.ANONYMOUS }).run(CatalogQuery())

        val (write, bytes, unknown) = server.sent
        assertEquals("POST", write.method)
        assertEquals("/api/orders", write.path)
        assertEquals("""{"customer":"ann","items":["ball"]}""", write.body?.decodeToString())
        assertEquals(
            listOf(
                Api.CLIENT_ID_HEADER, Api.REQUEST_ID_HEADER, "Content-Type", "Authorization", "Accept-Language",
                Api.TIME_ZONE_HEADER, "Accept",
            ),
            write.headers.keys.toList(),
        )
        assertEquals("application/json; charset=utf-8", write.headers["Content-Type"])
        assertEquals("Bearer new", write.headers["Authorization"])
        assertEquals("pt-BR", write.headers["Accept-Language"])
        assertEquals("America/Sao_Paulo", write.headers[Api.TIME_ZONE_HEADER])
        assertEquals("application/json; charset=utf-8", write.headers["Accept"])

        assertEquals("GET", bytes.method)
        assertNull(bytes.body)
        assertEquals("application/octet-stream", bytes.headers["Accept"])
        assertFalse("Content-Type" in bytes.headers, "no body, no type")
        assertFalse("Authorization" in bytes.headers, "a public action goes without credentials")

        assertFalse("Accept-Language" in unknown.headers || Api.TIME_ZONE_HEADER in unknown.headers, "nothing told")
        assertTrue(Api.CLIENT_ID_HEADER in unknown.headers)
    }
}
