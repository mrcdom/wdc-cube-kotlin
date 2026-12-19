package br.com.wdc.store.test.security

import br.com.wdc.framework.api.ApiAnswer
import br.com.wdc.framework.api.ApiCall
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.domain.exception.BusinessException
import br.com.wdc.framework.domain.exception.TooManyRequestsException
import br.com.wdc.framework.domain.exception.UnauthenticatedException
import br.com.wdc.store.domain.security.CryptoProvider
import br.com.wdc.store.domain.security.JceCryptoProvider
import br.com.wdc.store.domain.security.SessionListener
import br.com.wdc.store.persistence.client.HttpTransport
import br.com.wdc.store.persistence.client.RestAuthClient
import br.com.wdc.store.persistence.client.RestAuthenticationService
import br.com.wdc.store.persistence.client.RestConfig
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The session as the client holds it: what it keeps between runs, what it forgets, and what it refuses to keep. The
 * server here is a script — these are decisions the client makes on its own, whatever the server is.
 */
class ClientSessionStateTest {

    init {
        JsonInputFactory.installCommon()
        JsonOutputFactory.installCommon()
        CryptoProvider.BEAN.set(JceCryptoProvider())
    }

    /** The public calls of the sign-in, answered by the test; nothing else is expected. */
    private class ScriptedAuthServer : HttpTransport {
        override var accessTokenSupplier: (() -> String?)? = null
        override var refreshHandler: (suspend (staleToken: String) -> Boolean)? = null
        override var onAuthFailure: (() -> Unit)? = null
        override val clientId: String = "scripted-client"
        override suspend fun send(call: ApiCall): ApiAnswer = error("unexpected call: ${call.uri}")

        /** Each public call made: its path and its body. */
        val calls = ArrayList<Pair<String, String>>()

        var answer: (path: String) -> String = { "{}" }

        override suspend fun postJsonPublic(path: String, body: String): String {
            calls += path to body
            return answer(path)
        }

        override suspend fun postJson(path: String, body: String): String = error("unexpected call: $path")
        override suspend fun postJsonNullable(path: String, body: String): String? = error("unexpected call: $path")
        override suspend fun postJsonWithAuth(path: String, body: String, token: String): String = error("unexpected call: $path")
        override suspend fun getJsonPublic(path: String): String = error("unexpected call: $path")
        override suspend fun getBytes(path: String): ByteArray? = error("unexpected call: $path")
        override suspend fun putBytes(path: String, data: ByteArray): Boolean = error("unexpected call: $path")
    }

    private class HeardSession : SessionListener {
        var renewed = 0
        var lost = 0
        override fun sessionRenewed() { renewed++ }
        override fun sessionLost() { lost++ }
    }

    private companion object {
        const val KEPT =
            """{"accessToken":"access-1","refreshToken":"refresh-1","publicKeyBase64":"key-1","intentSignSecret":"secret-1","expiresAt":1900000000}"""

        const val CHALLENGE = """{"nonce":"nonce-1","salt":"c2FsdC1vZi10aGUtdXNlcg==","iterations":4096,"expiresAt":"2030-01-01T00:00:00Z"}"""

        fun session(serverSignature: String) =
            """{"userId":2,"accessToken":"access-1","refreshToken":"refresh-1","expiresAt":"2030-01-01T00:00:00Z",""" +
                """"publicKey":"key-1","intentSignKey":"secret-1","serverSignature":"$serverSignature"}"""
    }

    private fun restore(service: RestAuthenticationService, json: String) {
        service.readAuthState(JsonInputFactory.createStringInput(json).input)
    }

    private fun kept(service: RestAuthenticationService): String {
        val out = JsonOutputFactory.createStringOutput()
        service.writeAuthState(out.output)
        return out.resultString()
    }

    @Test
    fun theSessionKeptBetweenRuns_comesBackWhole_andTheCallsCarryItsToken() {
        val server = ScriptedAuthServer()
        val service = RestAuthenticationService(RestConfig(server))
        assertEquals("{}", kept(service), "nothing to keep before signing in")
        assertNull(server.accessTokenSupplier!!.invoke())

        // what another version wrote besides is ignored
        restore(service, KEPT.dropLast(1) + ""","somethingNewer":{"a":[1,2]}}""")

        assertEquals(KEPT, kept(service))
        assertEquals("access-1", server.accessTokenSupplier!!.invoke())
    }

    @Test
    fun aKeptSessionThatLacksOneOfItsTokens_isNotRestored() {
        val incomplete = listOf(
            """{"refreshToken":"refresh-1","publicKeyBase64":"key-1","expiresAt":1900000000}""",
            """{"accessToken":"access-1","publicKeyBase64":"key-1","expiresAt":1900000000}""",
            """{"accessToken":"access-1","refreshToken":"refresh-1","expiresAt":1900000000}""",
        )
        for (state in incomplete) {
            val server = ScriptedAuthServer()
            val service = RestAuthenticationService(RestConfig(server))

            restore(service, state)

            assertEquals("{}", kept(service), state)
            assertNull(server.accessTokenSupplier!!.invoke(), state)
        }
    }

    @Test
    fun signingOut_tellsTheServerWhichSessionEnds_andForgetsIt_evenIfTheServerCannotBeReached() {
        runBlocking {
            val server = ScriptedAuthServer()
            val service = RestAuthenticationService(RestConfig(server))
            restore(service, KEPT)

            service.signOut()

            assertEquals(listOf("/api/auth/logout" to """{"refreshToken":"refresh-1"}"""), server.calls)
            assertEquals("{}", kept(service))

            // no network: the session does not stay here because the server could not be told
            server.answer = { throw IllegalStateException("connection refused") }
            restore(service, KEPT)
            service.signOut()
            assertEquals("{}", kept(service))

            restore(service, KEPT)
            service.logout("refresh-1")
            assertEquals("{}", kept(service))

            // and with no session there is nothing to tell the server
            val asked = server.calls.size
            service.signOut()
            assertEquals(asked, server.calls.size)
        }
    }

    @Test
    fun aLostSession_isForgotten_andToldOnce_howeverManyCallsWereRefusedWithIt() {
        val server = ScriptedAuthServer()
        val service = RestAuthenticationService(RestConfig(server))
        val heard = HeardSession()
        service.setSessionListener(heard)
        restore(service, KEPT)

        // each call the server refused, and that could not renew the session, reports it
        server.onAuthFailure!!.invoke()
        server.onAuthFailure!!.invoke()

        assertEquals(1, heard.lost)
        assertEquals(0, heard.renewed)
        assertEquals("{}", kept(service))
    }

    @Test
    fun aRenewal_keepsTheNewTokens_andIsHeard_aRefusedOneIsNot() {
        runBlocking {
            val server = ScriptedAuthServer()
            val service = RestAuthenticationService(RestConfig(server))
            val heard = HeardSession()
            service.setSessionListener(heard)
            restore(service, KEPT)
            server.answer = { session("-").replace("access-1", "access-2").replace("refresh-1", "refresh-2") }

            assertTrue(server.refreshHandler!!.invoke("access-1"), "renewed: the refused call can be repeated")

            assertEquals(listOf("/api/auth/refresh" to """{"refreshToken":"refresh-1"}"""), server.calls)
            assertEquals("access-2", server.accessTokenSupplier!!.invoke())
            assertTrue("\"refreshToken\":\"refresh-2\"" in kept(service), kept(service))
            assertEquals(1, heard.renewed)

            // a call refused with the token already replaced does not renew again
            assertTrue(server.refreshHandler!!.invoke("access-1"))
            assertEquals(1, server.calls.size)

            server.answer = { throw UnauthenticatedException("HTTP 401") }
            assertFalse(server.refreshHandler!!.invoke("access-2"), "refused: the call is not repeated")
            assertEquals(1, heard.renewed)
        }
    }

    @Test
    fun withoutAnAuthenticationClient_theTransportCarriesNoSession() {
        val server = ScriptedAuthServer()
        val config = RestConfig(server)
        config.setAuthClientInstance(RestAuthClient(config))
        assertNotNull(server.accessTokenSupplier)
        assertNotNull(server.refreshHandler)
        assertNotNull(server.onAuthFailure)

        config.setAuthClientInstance(null)

        assertNull(config.authClient)
        assertNull(server.accessTokenSupplier)
        assertNull(server.refreshHandler)
        assertNull(server.onAuthFailure)
    }

    @Test
    fun aServerThatCannotProveItHoldsTheUsersVerifier_getsNoSession() {
        runBlocking {
            val server = ScriptedAuthServer()
            // it accepts any proof and signs with something it made up: it does not know the password's verifier
            server.answer = { path -> if (path == "/api/auth/challenge") CHALLENGE else session("bWFkZS11cA==") }
            val client = RestAuthClient(RestConfig(server))

            assertFailsWith<BusinessException> {
                client.login(
                    userName = "fulano",
                    password = "the-word-only-fulano-knows",
                )
            }

            assertEquals(listOf("/api/auth/challenge", "/api/auth/login"), server.calls.map { it.first })
            assertFalse(client.isAuthenticated, "the tokens of an impostor are not kept")
            assertNull(client.accessToken)
            assertNull(client.refreshToken)
            assertTrue(server.calls.none { "the-word-only-fulano-knows" in it.second }, "the password does not travel")
        }
    }

    @Test
    fun aRefusedProof_isNoSignIn_andHavingToWait_isToldAsSuch() {
        runBlocking {
            val server = ScriptedAuthServer()
            val client = RestAuthClient(RestConfig(server))

            server.answer = { path -> if (path == "/api/auth/challenge") CHALLENGE else throw UnauthenticatedException("HTTP 401") }
            val refused = client.login(
                userName = "fulano",
                password = "wrong",
            )
            assertNull(refused)
            assertFalse(client.isAuthenticated)

            server.answer = { throw TooManyRequestsException("HTTP 429", 30) }
            val wait = assertFailsWith<TooManyRequestsException> {
                client.login(
                    userName = "fulano",
                    password = "fulano",
                )
            }
            assertEquals(30L, wait.retryAfterSeconds)
        }
    }
}
