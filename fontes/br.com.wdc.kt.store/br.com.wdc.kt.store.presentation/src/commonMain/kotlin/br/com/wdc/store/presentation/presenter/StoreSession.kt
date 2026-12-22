package br.com.wdc.store.presentation.presenter

import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.ApiSession
import br.com.wdc.framework.api.security.Scram
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.store.api.session.SessionRenew
import br.com.wdc.store.api.session.SessionResume
import br.com.wdc.store.api.session.SessionStructs
import br.com.wdc.store.api.session.SessionStructs.SignedIn
import br.com.wdc.store.api.session.SignIn
import br.com.wdc.store.api.session.SignInChallenge
import br.com.wdc.store.api.session.SignOut
import kotlin.concurrent.Volatile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The API session of one app: the tokens the session's actions gave, which every other action carries. The same in
 * every presentation, the server's own (a remote view) included: there the actions run in the process, for the user
 * the access token names, as they would over HTTP.
 *
 * It signs in ([signIn], SCRAM-SHA-256: the password never leaves this process, and the server must prove it holds
 * the user's verifier), starts again from a token kept between runs ([resume]), renews the access token when an
 * action refuses it ([renew]) and ends ([signOut]). The session's actions are public: they go on [actions] without a
 * token.
 */
class StoreSession(private val actions: () -> ActionRunner) : ApiSession {

    /** What the actions that are not public carry; `null` with no session. */
    @Volatile
    override var accessToken: String? = null
        private set

    /**
     * Told after each renewal that took, outside the renewal's lock: the roles it brought ([roles]) are the user's now,
     * for the screens to offer what they allow.
     */
    var onRenewed: (suspend () -> Unit)? = null

    @Volatile
    private var refreshToken: String? = null

    /** The key that signs the web client's addresses for the user; `null` with no session. */
    @Volatile
    var intentSignKey: String? = null
        private set

    /**
     * The names of the user's roles, as the server said at the sign-in or at the last renewal: a renewal brings the
     * roles the user has now. Empty with no session.
     */
    @Volatile
    var roles: Set<String> = emptySet()
        private set

    /** The id of the session's user, as the server said at the sign-in or at the last renewal; `null` with no session. */
    @Volatile
    var userId: Long? = null
        private set

    /** One renewal at a time: the server replaces the refresh token on each, so a second with the same would be refused. */
    private val renewing = Mutex()

    /** Whether the session started and has not ended. */
    val isOpen: Boolean get() = refreshToken != null

    /**
     * Signs [userName] in. `null` when the user or the password is wrong, or no user is named; too many failures for the user make it wait
     * ([ApiException] `api.TOO_MANY_REQUESTS`). [IllegalStateException] when the server could not prove it holds the
     * user's credentials (the session it opened is ended at once).
     */
    suspend fun signIn(userName: String, password: String): SignedIn? {
        // nobody is named so: the server would refuse the request itself (`api.INVALID_INPUT`)
        if (userName.isBlank()) return null
        val challenge = actions().run(SignInChallenge(userName)).challenge
        val response = Scram.current().respond(
            userName = userName,
            password = password,
            nonce = challenge.nonce,
            saltBase64 = challenge.salt,
            iterations = challenge.iterations,
        )
        val signedIn = try {
            actions().run(SignIn(SignIn.Credentials(userName, response.proof, challenge.nonce))).signedIn
        } catch (refused: ApiException) {
            if (refused.error == SessionStructs.Error.INVALID_CREDENTIALS) return null
            throw refused
        }
        if (!response.serverIsAuthentic(signedIn.serverSignature.orEmpty())) {
            // the persistent sign-in it made too: the client throws it away with the rest
            quietlySignOut(signedIn.refreshToken, signedIn.persistentToken)
            throw IllegalStateException("The server could not prove it holds the user's credentials")
        }
        start(signedIn)
        return signedIn
    }

    /** Starts the session with the persistent token of an earlier sign-in; `null` when the token is no longer good. */
    suspend fun resume(persistentToken: String): SignedIn? {
        val signedIn = try {
            actions().run(SessionResume(persistentToken)).signedIn
        } catch (refused: ApiException) {
            if (refused.error == SessionStructs.Error.INVALID_CREDENTIALS) return null
            throw refused
        }
        start(signedIn)
        return signedIn
    }

    /**
     * Renews the access token after an action refused [refused]: `true` if the action can go again with the current
     * one. Calls refused together all come here: the first renews, the others find the token already replaced. A
     * session the server will not renew ends here; a server that cannot be reached goes to the caller, the session kept.
     * A refusal of a session that was replaced meanwhile (a sign-out, a new sign-in) ends nothing: the action goes again
     * with what there is now.
     */
    override suspend fun renew(refused: String): Boolean {
        var renewedHere = false
        val renewed = renewing.withLock { renewLocked(refused).also { renewedHere = it == RENEWED } } != ENDED
        if (renewedHere) onRenewed?.invoke()
        return renewed
    }

    private suspend fun renewLocked(refused: String): Int {
        val current = accessToken
        if (current != null && current != refused) return ALREADY
        val refresh = refreshToken ?: return ENDED
        val renewed = try {
            actions().run(SessionRenew(refresh)).signedIn
        } catch (failed: ApiException) {
            if (failed.error == SessionStructs.Error.INVALID_CREDENTIALS || failed.error == Api.Error.SESSION_EXPIRED) {
                if (refresh != refreshToken) return ALREADY
                clear()
                return ENDED
            }
            throw failed
        }
        if (refresh != refreshToken) return ALREADY
        start(renewed)
        return RENEWED
    }

    /**
     * Ends the session and the persistent sign-in of [persistentToken], here and on the server; a server that cannot be
     * reached leaves them to expire there. After a renewal under way, so that the session it renewed is the one ended.
     */
    suspend fun signOut(persistentToken: String? = null) {
        val refresh = renewing.withLock {
            refreshToken.also { clear() }
        }
        if (refresh != null || persistentToken != null) quietlySignOut(refresh, persistentToken)
    }

    /** Forgets the session here only: for one the server already ended. */
    fun clear() {
        accessToken = null
        refreshToken = null
        intentSignKey = null
        roles = emptySet()
        userId = null
    }

    private fun start(signedIn: SignedIn) {
        accessToken = signedIn.accessToken
        refreshToken = signedIn.refreshToken
        intentSignKey = signedIn.intentSignKey
        roles = signedIn.user.roles.toSet()
        userId = signedIn.user.id
    }

    private suspend fun quietlySignOut(refresh: String?, persistentToken: String? = null) {
        try {
            actions().run(SignOut(refresh, persistentToken))
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (failed: Exception) {
            LOG.warn("The session could not be ended on the server: {}", failed.message)
        }
    }

    private companion object {
        val LOG = Log.getLogger("StoreSession")

        /** What a renewal came to: the token renewed here, already replaced meanwhile, or the session over. */
        const val RENEWED = 0
        const val ALREADY = 1
        const val ENDED = 2
    }
}
