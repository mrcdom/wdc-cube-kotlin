package br.com.wdc.store.test.util

import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.HttpActionRunner
import br.com.wdc.store.api.session.SessionRenew
import br.com.wdc.store.api.session.SessionStructs
import br.com.wdc.store.api.session.SessionStructs.SignedIn
import br.com.wdc.store.api.session.SignIn
import br.com.wdc.store.api.session.SignInChallenge
import br.com.wdc.store.api.session.SignOut
import br.com.wdc.store.domain.security.AuthenticationService
import br.com.wdc.store.domain.security.ChallengeResult
import br.com.wdc.store.domain.security.CryptoProvider
import br.com.wdc.store.domain.security.Scram
import br.com.wdc.store.persistence.client.HttpTransport
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.io.encoding.Base64
import kotlin.time.Instant

/**
 * A client's session for the tests that talk to the API over HTTP: signed in through the session's actions, its tokens
 * in view (the app's [br.com.wdc.store.presentation.presenter.StoreSession] keeps them to itself), and carried by
 * [transport] on every call — the repositories' too, which it renews on a refused token, as their client did.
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

    /** Makes [transport] carry this session, and renew it when the server refuses its token. */
    fun attach(): TestSession = apply {
        transport.accessTokenSupplier = { accessToken }
        transport.refreshHandler = { stale -> renew(stale) }
        transport.onAuthFailure = { signedIn = null }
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

    /**
     * [plain] ciphered with the session's RSA key, as `/api/repo/user` wants a password. The key is the server's, read
     * where the server keeps it: the tests run it in their own process.
     */
    fun encryptPassword(plain: String): String {
        val token = accessToken ?: error("No session: sign in first")
        val publicKey = AuthenticationService.BEAN.get().resolveToken(token)?.publicKeyBase64 ?: error("No session key")
        return Base64.encode(CryptoProvider.BEAN.get().rsaEncryptOaep(publicKey, plain.encodeToByteArray()))
    }
}
