package br.com.wdc.store.test.util

import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.HttpActionRunner
import br.com.wdc.store.api.session.SessionRenew
import br.com.wdc.store.api.session.SessionStructs
import br.com.wdc.store.api.session.SessionStructs.SignedIn
import br.com.wdc.store.api.session.SignIn
import br.com.wdc.store.api.session.SignInChallenge
import br.com.wdc.store.api.session.SignOut
import br.com.wdc.store.domain.security.ChallengeResult
import br.com.wdc.store.domain.security.Scram
import br.com.wdc.store.api.client.HttpTransport
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Instant

/**
 * A client's session for the tests that talk to the API over HTTP: signed in through the session's actions, its tokens
 * in view (the app's [br.com.wdc.store.presentation.presenter.StoreSession] keeps them to itself), and carried by
 * [transport] on every call. A test renews it by hand ([renew]), as the app's session does on a refused token.
 */
class TestSession(private val transport: HttpTransport) {

    private val actions = HttpActionRunner(transport)
    private val renewing = Mutex()

    /** What the last sign-in or renewal answered; `null` without a session. */
    @Volatile
    var signedIn: SignedIn? = null
        private set

    val accessToken: String? get() = signedIn?.accessToken
    val refreshToken: String? get() = signedIn?.refreshToken

    /** Makes [transport] carry this session's token. */
    fun attach(): TestSession = apply {
        transport.accessTokenSupplier = { accessToken }
    }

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

    /** Renews the session after [stale] was refused: `true` if a call can go again with the current token. */
    suspend fun renew(stale: String): Boolean = renewing.withLock {
        val current = signedIn ?: return@withLock false
        if (current.accessToken != stale) return@withLock true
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
