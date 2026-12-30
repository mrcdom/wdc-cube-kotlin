package br.com.wdc.framework.api.session

import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.ApiSession
import br.com.wdc.framework.api.security.Scram
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.api.session.SessionStructs.SessionUser
import br.com.wdc.framework.api.session.SessionStructs.SignedIn
import kotlin.concurrent.Volatile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The API session of one application, its client's: the tokens the session's actions gave, which every other action
 * carries. The same in every presentation, the server's own (a remote view) included: there the actions run in the process, for the user
 * the access token names, as they would over HTTP.
 *
 * It signs in ([signIn], SCRAM-SHA-256: the password never leaves this process, and the server must prove it holds
 * the user's verifier), starts again from a token kept between runs ([resume]), renews the access token when an
 * action refuses it ([renew]), telling its application the user the renewal answered, and ends ([signOut], or with
 * its application, [close]). The session's actions are public: they go on [actions] without a token.
 */
class UserSession(private val actions: () -> ActionRunner) : ApiSession {

    /** What the actions that are not public carry; `null` with no session. */
    @Volatile
    override var accessToken: String? = null
        private set

    /**
     * Told the user each renewal that took answered, outside the renewal's lock: the application takes them as its
     * user, whose name and roles may have changed.
     */
    var onRenewed: (suspend (SessionUser) -> Unit)? = null

    @Volatile
    private var refreshToken: String? = null

    /** The persistent token the session started with, when the client keeps the user signed in: a sign-out ends it. */
    @Volatile
    private var persistentToken: String? = null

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

    /**
     * Whether its application ended ([close]): from then on the session neither starts nor signs out, and a sign-in
     * that finishes later is ended at once.
     */
    @Volatile
    var isClosed: Boolean = false
        private set

    /** One renewal at a time: the server replaces the refresh token on each, so a second with the same would be refused. */
    private val renewing = Mutex()

    /** Whether the session started and has not ended. */
    val isOpen: Boolean get() = refreshToken != null

    /**
     * Signs [userName] in, and returns the session's start: the user, and the token that remembers the sign-in. A
     * blank name is the caller's to refuse, before it asks the server.
     *
     * @throws ApiException `session.INVALID_CREDENTIALS` when the user or the password is wrong; `api.TOO_MANY_REQUESTS`
     *   when the user failed too often and must wait
     * @throws IllegalStateException when the server could not prove it holds the user's credentials, or when the
     *   session was closed ([close]) before the sign-in finished: either way the session the server opened, and its
     *   persistent sign-in, are ended at once
     */
    suspend fun signIn(userName: String, password: String): SignedIn {
        val challenge = actions().run(SignInChallenge(userName)).challenge
        val response = Scram.current().respond(
            userName = userName,
            password = password,
            nonce = challenge.nonce,
            saltBase64 = challenge.salt,
            iterations = challenge.iterations,
        )
        val signedIn = actions().run(SignIn(SignIn.Credentials(userName, response.proof, challenge.nonce))).signedIn
        if (!response.serverIsAuthentic(signedIn.serverSignature.orEmpty())) {
            // the persistent sign-in it made too: the client throws it away with the rest
            quietlySignOut(signedIn.refreshToken, signedIn.persistentToken)
            throw IllegalStateException("The server could not prove it holds the user's credentials")
        }
        if (!start(signedIn, signedIn.persistentToken)) {
            // no client is left to keep its persistent token: it goes with the session
            quietlySignOut(signedIn.refreshToken, signedIn.persistentToken)
            throw IllegalStateException(CLOSED)
        }
        return signedIn
    }

    /**
     * Starts the session with the persistent token of an earlier sign-in, and returns its user; `null` when the token
     * is no longer good.
     *
     * @throws IllegalStateException when the session was closed ([close]) before the resume finished: the session
     *   the server opened is ended at once, and the persistent sign-in stays, for the client that keeps its token
     */
    suspend fun resume(persistentToken: String): SessionUser? {
        val signedIn = try {
            actions().run(SessionResume(persistentToken)).signedIn
        } catch (refused: ApiException) {
            if (refused.error == SessionStructs.Error.INVALID_CREDENTIALS) return null
            throw refused
        }
        if (!start(signedIn, persistentToken)) {
            // the client still keeps its token: only the session ends
            quietlySignOut(signedIn.refreshToken, null)
            throw IllegalStateException(CLOSED)
        }
        return signedIn.user
    }

    /**
     * Renews the access token after an action refused [refused]: `true` if the action can go again with the current
     * one. Calls refused together all come here: the first renews, the others find the token already replaced. A
     * session the server will not renew ends here; a server that cannot be reached goes to the caller, the session kept.
     * A refusal of a session that was replaced meanwhile (a sign-out, a new sign-in) ends nothing: the action goes again
     * with what there is now.
     */
    override suspend fun renew(refused: String): Boolean {
        var renewedFor: SessionUser? = null
        val renewed = renewing.withLock {
            renewLocked(refused) { renewedFor = it }
        }
        renewedFor?.let { user -> onRenewed?.invoke(user) }
        return renewed != ENDED
    }

    private suspend fun renewLocked(refused: String, renewedFor: (SessionUser) -> Unit): Int {
        if (isClosed) return ENDED
        val current = accessToken
        if (current != null && current != refused) return ALREADY
        val refresh = refreshToken ?: return ENDED
        val renewed = try {
            actions().run(SessionRenew(refresh)).signedIn
        } catch (failed: ApiException) {
            if (failed.error == SessionStructs.Error.INVALID_CREDENTIALS || failed.error == Api.Error.SESSION_EXPIRED) {
                if (refresh != refreshToken) return ALREADY
                end()
                return ENDED
            }
            throw failed
        }
        if (isClosed) {
            // closed while it renewed: no one uses the session it renewed
            quietlySignOut(renewed.refreshToken, null)
            return ENDED
        }
        if (refresh != refreshToken) return ALREADY
        if (!start(renewed, persistentToken)) {
            quietlySignOut(renewed.refreshToken, null)
            return ENDED
        }
        renewedFor(renewed.user)
        return RENEWED
    }

    /**
     * Ends the session, here and on the server, and the persistent sign-in it started with: a copy of its token kept
     * elsewhere signs no one in afterwards. A server that cannot be reached leaves them to expire there. After a
     * renewal under way, so that the session it renewed is the one ended. Once the session was closed ([close]) it
     * does nothing: the persistent sign-in stays, for the client that keeps it.
     */
    suspend fun signOut() {
        if (isClosed) return
        var persistent: String? = null
        val refresh = renewing.withLock {
            if (isClosed) return
            persistent = persistentToken
            refreshToken.also { forget() }
        }
        if (refresh != null || persistent != null) quietlySignOut(refresh, persistent)
    }

    /**
     * Closes the session when its application ends: it is forgotten here at once, and from then on it neither starts
     * nor signs out. Returns the sign-out of its session on the server, for the caller to run where it outlives the
     * application; `null` when no session was open. The persistent sign-in it started with stays, for the client that
     * keeps its token to sign in with it again. A sign-in still on its way is ended when it comes ([signIn]).
     * Once: a second call does nothing.
     */
    fun close(): (suspend () -> Unit)? {
        if (isClosed) return null
        isClosed = true
        val refresh = refreshToken
        forget()
        return refresh?.let { { quietlySignOut(it, null) } }
    }

    // :: Internal

    /**
     * Starts the session; `false`, starting nothing, once it was closed. A [close] at the same time is seen by one of
     * the two at least: the tokens are written before [isClosed] is read here, and [close] writes it before it reads
     * them.
     */
    private fun start(signedIn: SignedIn, persistent: String?): Boolean {
        if (isClosed) return false
        accessToken = signedIn.accessToken
        refreshToken = signedIn.refreshToken
        persistentToken = persistent
        roles = signedIn.user.roles.toSet()
        userId = signedIn.user.id
        if (isClosed) {
            forget()
            return false
        }
        return true
    }

    /** The server ended the session: what it carries is forgotten, and the persistent sign-in stays, for a sign-out. */
    private fun end() {
        accessToken = null
        refreshToken = null
        roles = emptySet()
        userId = null
    }

    /** Forgets everything here, the persistent token included. */
    private fun forget() {
        end()
        persistentToken = null
    }

    private suspend fun quietlySignOut(refresh: String?, persistentToken: String?) {
        try {
            actions().run(SignOut(refresh, persistentToken))
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (failed: Exception) {
            LOG.warn("The session could not be ended on the server: {}", failed.message)
        }
    }

    private companion object {
        val LOG = Log.getLogger("UserSession")

        const val CLOSED = "The application was released: the session was not started"

        /** What a renewal came to: the token renewed here, already replaced meanwhile, or the session over. */
        const val RENEWED = 0
        const val ALREADY = 1
        const val ENDED = 2
    }
}
