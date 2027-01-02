package br.com.wdc.framework.api.session

import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.security.CryptoProvider
import br.com.wdc.framework.api.security.JceCryptoProvider
import br.com.wdc.framework.api.security.Scram
import br.com.wdc.framework.api.session.SessionStructs.SessionUser
import br.com.wdc.framework.api.session.SessionStructs.SignedIn
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking

/**
 * The session as the client holds it: what it keeps, what it forgets, and what it refuses to keep. The server here is
 * a script — these are decisions the client makes on its own, whatever the server is.
 */
class ClientSessionStateTest {

    init {
        JsonInputFactory.installCommon()
        JsonOutputFactory.installCommon()
        CryptoProvider.BEAN.set(JceCryptoProvider())
    }

    /** The session's actions, answered by the test; nothing else is expected. */
    private class ScriptedServer : ActionRunner {
        /** Each action sent, as it was sent. */
        val calls = ArrayList<ApiAction<*>>()

        var answer: (ApiAction<*>) -> Any = { error("unexpected call: $it") }

        @Suppress("UNCHECKED_CAST")
        override suspend fun <O> run(action: ApiAction<O>): O {
            calls += action
            return answer(action) as O
        }
    }

    private companion object {
        val NO_TIME = ApiTiming(Duration.ZERO, Duration.ZERO)

        val CHALLENGE = SignInChallenge.Outcome(
            SignInChallenge.Challenge("nonce-1", "c2FsdC1vZi10aGUtdXNlcg==", 4096, "2030-01-01T00:00:00Z"), NO_TIME,
        )

        fun signedIn(serverSignature: String? = null) = SignedIn(
            SessionUser(2, "John Doe", listOf("CUSTOMER")), "access-1", "refresh-1", "2030-01-01T00:00:00Z",
            serverSignature = serverSignature,
        )

        /** The challenge, then [signIn] for the proof. */
        fun scripted(signIn: (SignIn) -> Any): (ApiAction<*>) -> Any = { action ->
            when (action) {
                is SignInChallenge -> CHALLENGE
                is SignIn -> signIn(action)
                is SignOut -> SignOut.Outcome(NO_TIME)
                else -> error("unexpected call: $action")
            }
        }
    }

    @Test
    fun aServerThatCannotProveItHoldsTheUsersVerifier_getsNoSession_andTheOneItOpenedIsEnded() = runBlocking {
        val server = ScriptedServer()
        // it accepts any proof and signs with something it made up: it does not know the password's verifier
        server.answer = scripted { SignIn.Outcome(signedIn(serverSignature = "bWFkZS11cA=="), NO_TIME) }
        val session = UserSession { server }

        assertFailsWith<IllegalStateException> { session.signIn("jdoe", "the-word-only-jdoe-knows") }

        assertEquals(listOf("SignInChallenge", "SignIn", "SignOut"), server.calls.map { it::class.simpleName })
        assertEquals("refresh-1", (server.calls.last() as SignOut).refreshToken, "the impostor's session is ended")
        assertFalse(session.isOpen, "its tokens are not kept")
        assertNull(session.accessToken)
        assertTrue(server.calls.none { "the-word-only-jdoe-knows" in it.toString() }, "the password does not travel")
    }

    @Test
    fun aRefusedProof_isARefusalWithItsCode_andHavingToWait_isToldAsSuch() = runBlocking {
        val server = ScriptedServer()
        val session = UserSession { server }

        server.answer = scripted { throw ApiException(SessionStructs.Error.INVALID_CREDENTIALS) }
        val wrong = assertFailsWith<ApiException> { session.signIn("jdoe", "wrong") }
        assertEquals(SessionStructs.Error.INVALID_CREDENTIALS, wrong.error)
        assertFalse(session.isOpen)

        server.answer = { throw ApiException(Api.Error.TOO_MANY_REQUESTS, "Wait", mapOf("seconds" to "30")) }
        val wait = assertFailsWith<ApiException> { session.signIn("jdoe", "jdoe") }
        assertEquals(Api.Error.TOO_MANY_REQUESTS, wait.error)
        assertEquals("30", wait.params["seconds"])
    }

    @Test
    fun aPersistentTokenTheServerNoLongerTakes_opensNoSession() = runBlocking {
        val server = ScriptedServer()
        val session = UserSession { server }

        server.answer = { throw ApiException(SessionStructs.Error.INVALID_CREDENTIALS) }
        assertNull(session.resume("old-token"))
        assertFalse(session.isOpen)

        server.answer = { SessionResume.Outcome(signedIn(), NO_TIME) }
        assertEquals(2L, session.resume("good-token")!!.id)
        assertEquals("access-1", session.accessToken)
    }

    @Test
    fun signingOut_tellsTheServerWhichSessionEnds_andForgetsIt_evenIfTheServerCannotBeReached() = runBlocking {
        val server = ScriptedServer()
        val session = UserSession { server }
        server.answer = { SessionResume.Outcome(signedIn(), NO_TIME) }
        session.resume("token")

        server.answer = { throw ApiException(Api.Error.UNAVAILABLE) }
        session.signOut()

        val signOut = server.calls.last() as SignOut
        assertEquals("refresh-1", signOut.refreshToken)
        assertEquals("token", signOut.persistentToken, "the persistent sign-in it started with ends too")
        assertFalse(session.isOpen)
        assertNull(session.accessToken)
    }

    @Test
    fun aClosedSession_isForgottenAtOnce_andItsSignOutLeavesThePersistentSignIn() = runBlocking {
        val server = ScriptedServer()
        val session = UserSession { server }
        server.answer = { action -> if (action is SignOut) SignOut.Outcome(NO_TIME) else SessionResume.Outcome(signedIn(), NO_TIME) }
        session.resume("token")

        val signOut = assertNotNull(session.close(), "a session was open")
        assertTrue(session.isClosed)
        assertFalse(session.isOpen)
        assertNull(session.accessToken)
        assertEquals(listOf("SessionResume"), server.calls.map { it::class.simpleName }, "nothing is asked yet")

        signOut()
        assertEquals(SignOut("refresh-1", null), server.calls.last(), "only the session ends")

        session.signOut()
        assertNull(session.close(), "once")
        assertEquals(2, server.calls.size, "a closed session signs nothing out")
    }

    @Test
    fun aSignInThatFinishesOnAClosedSession_isEndedAtOnce_withThePersistentSignInItMade() = runBlocking {
        val server = ScriptedServer()
        val session = UserSession { server }
        // the server holds jdoe's verifier: it signs as the client expects
        val signature = Scram.current().respond("jdoe", "jdoe", CHALLENGE.challenge.nonce, CHALLENGE.challenge.salt, 4096)
            .expectedServerSignature
        server.answer = scripted {
            // the application ends while the server answers
            assertNull(session.close(), "no session yet")
            SignIn.Outcome(signedIn(serverSignature = signature).copy(persistentToken = "made-now"), NO_TIME)
        }

        val failed = assertFailsWith<IllegalStateException> { session.signIn("jdoe", "jdoe") }

        assertTrue("released" in failed.message.orEmpty(), "the server proved itself: the closed session refused it")
        assertFalse(session.isOpen)
        assertEquals(SignOut("refresh-1", "made-now"), server.calls.last())
    }

    @Test
    fun aResumeThatFinishesOnAClosedSession_endsOnlyTheSession() = runBlocking {
        val server = ScriptedServer()
        val session = UserSession { server }
        session.close()
        server.answer = { action -> if (action is SignOut) SignOut.Outcome(NO_TIME) else SessionResume.Outcome(signedIn(), NO_TIME) }

        assertFailsWith<IllegalStateException> { session.resume("token") }

        assertFalse(session.isOpen)
        assertEquals(SignOut("refresh-1", null), server.calls.last(), "the client keeps its token, which stays good")
    }
}
