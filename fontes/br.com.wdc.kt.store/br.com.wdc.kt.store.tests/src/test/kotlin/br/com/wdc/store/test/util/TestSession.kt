package br.com.wdc.store.test.util

import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.ApiSession
import br.com.wdc.framework.api.HttpActionRunner
import br.com.wdc.framework.api.security.Scram
import br.com.wdc.store.api.client.HttpTransport
import br.com.wdc.framework.api.session.SessionRenew
import br.com.wdc.framework.api.session.SessionStructs
import br.com.wdc.framework.api.session.SessionStructs.SignedIn
import br.com.wdc.framework.api.session.SignIn
import br.com.wdc.framework.api.session.SignInChallenge
import br.com.wdc.framework.api.session.SignOut
import br.com.wdc.framework.domain.security.ChallengeResult
import br.com.wdc.store.domain.security.respond
import kotlin.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A client's session for the tests that talk to the API over HTTP: signed in through the session's actions, its tokens
 * in view (the app's [br.com.wdc.framework.api.session.UserSession] keeps them to itself). Its runner
 * ([actions]) carries the token on every call and renews it once when it is refused as expired, as the app's does; a
 * test may also renew it by hand ([renew]).
 */
class TestSession(transport: HttpTransport) : ApiSession {

    /** The server's actions over [transport], for this session. */
    val actions: ActionRunner = HttpActionRunner(transport, session = { this })
    private val renewing = Mutex()

    /** What the last sign-in or renewal answered; `null` without a session. */
    @Volatile
    var signedIn: SignedIn? = null
        private set

    override val accessToken: String? get() = signedIn?.accessToken
    val refreshToken: String? get() = signedIn?.refreshToken

    /** Signs [userName] in with SCRAM; `null` when the user or the password is wrong. */
    suspend fun signIn(userName: String, password: String = userName): SignedIn? {
        val challenge = actions.run(SignInChallenge(userName)).challenge
        val response = Scram.current().respond(
            userName, password,
            ChallengeResult(challenge.nonce, challenge.salt, challenge.iterations, Instant.parse(challenge.expiresAt)),
        )
        val answer = try {
            actions.run(SignIn(SignIn.Credentials(userName, response.proof, challenge.nonce))).signedIn
        } catch (refused: ApiException) {
            if (refused.error == SessionStructs.Error.INVALID_CREDENTIALS) return null
            throw refused
        }
        check(response.serverIsAuthentic(answer.serverSignature.orEmpty())) { "The server did not prove it holds the verifier" }
        signedIn = answer
        return answer
    }

    /** Renews the session after [refused] was refused: `true` if a call can go again with the current token. */
    override suspend fun renew(refused: String): Boolean = renewing.withLock {
        val current = signedIn ?: return@withLock false
        if (current.accessToken != refused) return@withLock true
        try {
            signedIn = actions.run(SessionRenew(current.refreshToken)).signedIn
            true
        } catch (refused: ApiException) {
            if (refused.error != SessionStructs.Error.INVALID_CREDENTIALS) throw refused
            signedIn = null
            false
        }
    }

    /** Ends the session on the server, and forgets it here. */
    suspend fun logout() {
        val refresh = refreshToken ?: return
        signedIn = null
        actions.run(SignOut(refresh))
    }
}
