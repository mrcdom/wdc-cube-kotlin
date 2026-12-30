package br.com.wdc.framework.api

import br.com.wdc.framework.api.sample.CatalogQuery
import br.com.wdc.framework.api.sample.OrderQuery
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** The runner carries the session's token, and renews one refused as expired once ([ApiSession.renew]). */
class HttpActionRunnerRenewalTest {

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

    /** Refuses every token but [good], as the server refuses an expired one; keeps the tokens it was sent. */
    private class Server(private val good: String) : ActionTransport {
        val tokens = ArrayList<String?>()

        override suspend fun send(call: ActionCall): ApiAnswer {
            tokens += call.accessToken
            return if (call.public) {
                ApiAnswer(200, "[]".encodeToByteArray())
            } else if (call.accessToken == good) {
                ApiAnswer(200, """{"customer":"ann","items":["ball"]}""".encodeToByteArray())
            } else {
                ApiAnswer(401, """{"code":"api.SESSION_EXPIRED"}""".encodeToByteArray())
            }
        }
    }

    @Test
    fun aTokenRefusedAsExpired_isRenewedOnce_andTheActionGoesAgain() = runTest {
        val session = FakeSession("old", renewsTo = listOf("new"))
        val server = Server(good = "new")
        val runner = HttpActionRunner(server, session = { session })

        assertEquals("ann", runner.run(OrderQuery(7)).order.customer)
        assertEquals(listOf("old"), session.refused)
        assertEquals(listOf<String?>("old", "new"), server.tokens)
    }

    @Test
    fun aRenewedTokenRefusedAgain_isNotRenewedTwice() = runTest {
        val session = FakeSession("old", renewsTo = listOf("newer", "newest"))
        val server = Server(good = "newest")
        val runner = HttpActionRunner(server, session = { session })

        assertEquals(Api.Error.SESSION_EXPIRED, assertFailsWith<ApiException> { runner.run(OrderQuery(7)) }.error)
        assertEquals(listOf("old"), session.refused, "one renewal per call")
        assertEquals(listOf<String?>("old", "newer"), server.tokens)
    }

    @Test
    fun aSessionThatCannotRenew_letsTheRefusalThrough() = runTest {
        val session = FakeSession("old", renewsTo = emptyList())
        val server = Server(good = "new")
        val runner = HttpActionRunner(server, session = { session })

        assertEquals(Api.Error.SESSION_EXPIRED, assertFailsWith<ApiException> { runner.run(OrderQuery(7)) }.error)
        assertEquals(listOf<String?>("old"), server.tokens)
    }

    @Test
    fun withoutAToken_thereIsNothingToRenew() = runTest {
        val session = FakeSession(null, renewsTo = listOf("new"))
        val server = Server(good = "new")
        val runner = HttpActionRunner(server, session = { session })

        assertFailsWith<ApiException> { runner.run(OrderQuery(7)) }
        assertEquals(emptyList(), session.refused)
    }

    @Test
    fun a401WithoutTheCode_isNotRenewed() = runTest {
        // a proxy's or the pipeline's 401: no code says the token expired, so nothing is renewed
        val session = FakeSession("old", renewsTo = listOf("new"))
        val runner = HttpActionRunner(object : ActionTransport {
            override suspend fun send(call: ActionCall) =
                ApiAnswer(401, "<html>Unauthorized</html>".encodeToByteArray())
        }, session = { session })

        assertEquals(Api.Error.SESSION_EXPIRED, assertFailsWith<ApiException> { runner.run(OrderQuery(7)) }.error)
        assertEquals(emptyList(), session.refused)
    }

    @Test
    fun aPublicAction_carriesNoToken() = runTest {
        val server = Server(good = "new")
        val runner = HttpActionRunner(server, session = { FakeSession("new", renewsTo = emptyList()) })

        runner.run(CatalogQuery())
        assertNull(server.tokens.single())
    }
}
