package br.com.wdc.store.test.security

import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.ApiAction
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.ApiTiming
import br.com.wdc.framework.api.session.SessionRenew
import br.com.wdc.framework.api.session.SessionResume
import br.com.wdc.framework.api.session.SessionStructs
import br.com.wdc.framework.api.session.SessionStructs.SessionUser
import br.com.wdc.framework.api.session.SessionStructs.SignedIn
import br.com.wdc.framework.api.session.UserSession
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

/**
 * The session when several actions are refused at once: HTTP no longer blocks, so the calls of two actions can be on
 * the way together, both with the expired token. The server replaces the refresh token on each renewal; a second
 * renewal with the old one would be refused and lose the session.
 */
class SessionRenewalTest {

    /** A server that renews the session once per refresh token, and resumes it from any persistent token. */
    private class FakeServer : ActionRunner {
        var renewals = 0
        private var refreshToken = "r1"

        private fun signedIn(access: String, refresh: String) =
            SignedIn(SessionUser(1, "John Doe", listOf("CUSTOMER")), access, refresh, "2030-01-01T00:00:00Z", "k")

        @Suppress("UNCHECKED_CAST")
        override suspend fun <O> run(action: ApiAction<O>): O = when (action) {
            is SessionResume -> SessionResume.Outcome(signedIn("old", refreshToken), ApiTiming(Duration.ZERO, Duration.ZERO)) as O
            is SessionRenew -> {
                yield() // lets the other refused calls ask too
                if (action.token != refreshToken) throw ApiException(SessionStructs.Error.INVALID_CREDENTIALS)
                renewals++
                refreshToken = "r${renewals + 1}"
                SessionRenew.Outcome(signedIn("new$renewals", refreshToken), ApiTiming(Duration.ZERO, Duration.ZERO)) as O
            }
            else -> error("not expected: $action")
        }
    }

    @Test
    fun callsRefusedTogether_renewTheSessionOnce_andAllGoOn() = runBlocking {
        val server = FakeServer()
        val session = UserSession { server }
        session.resume("persistent")

        val renewed = List(3) { async { session.renew("old") } }.awaitAll()

        assertEquals(listOf(true, true, true), renewed)
        assertEquals(1, server.renewals, "one renewal for all")
        assertEquals("new1", session.accessToken)
        assertTrue(session.isOpen, "the session was kept")
    }

    @Test
    fun aCallRefusedWithATokenAlreadyReplaced_goesAgainWithoutRenewing() = runBlocking {
        val server = FakeServer()
        val session = UserSession { server }
        session.resume("persistent")
        assertTrue(session.renew("old"))

        assertTrue(session.renew("old"), "the token it was refused with is no longer the session's")
        assertEquals(1, server.renewals)
    }

    @Test
    fun aRenewalTheServerRefuses_endsTheSession() = runBlocking {
        val server = FakeServer()
        val session = UserSession { server }
        session.resume("persistent")
        server.run(SessionRenew("r1")) // the refresh token was spent elsewhere

        assertFalse(session.renew("old"))
        assertFalse(session.isOpen)
        assertNull(session.accessToken)
    }
}
