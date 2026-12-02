package br.com.wdc.store.domain.security

import br.com.wdc.framework.commons.serialization.ExtensibleObjectInput
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.commons.util.AtomicRef

/**
 * Signs users in and keeps their sessions. On the server it is the implementation itself; in a client, a proxy to
 * the server's `/api/auth`.
 */
interface AuthenticationService {

    /** Starts [userName]'s sign-in: a single-use nonce and the parameters of the user's verifier ([Scram]). */
    suspend fun challenge(userName: String): ChallengeResult

    /**
     * Ends the sign-in: [proof] is the client's SCRAM proof (Base64) for the [nonce] of a [challenge] made for
     * [userName]. `null` when the proof is wrong, the nonce is unknown, expired or someone else's, or the user does not
     * exist — the same answer for all. Too many failures for a user make it wait:
     * [br.com.wdc.framework.domain.exception.TooManyRequestsException], with the seconds to wait.
     */
    suspend fun login(userName: String, proof: String, nonce: String): AuthResult?

    suspend fun refresh(refreshToken: String): AuthResult?

    suspend fun logout(refreshToken: String)

    fun resolveToken(jwtToken: String): SecurityContext?

    /**
     * Ends every session of the user, on every server instance, so that no token decides with what the user no longer
     * is: called when the user's roles, login or password change, and when the user is deleted. What is signed in as
     * the user on a server and holds no session — a remote view, whose presenters run there — is signed out too, once
     * the change is committed. A client keeps no one else's sessions: there, it does nothing.
     */
    suspend fun endSessionsOf(userId: Long) {}

    // :: The session a client holds. The server holds none: there, these do nothing.

    /**
     * Whether this service holds the session a [login] makes, and sends its tokens with the calls that follow: a
     * client's does. The server's does not — whoever signs in through it in the server's own process (a remote view's
     * presenters) proved a password and has no call to authorize with the session, which is then ended at once
     * instead of lasting, unused, for as long as its refresh token would.
     */
    val holdsSession: Boolean get() = false

    fun writeAuthState(out: ExtensibleObjectOutput) {}

    fun readAuthState(input: ExtensibleObjectInput) {}

    /** Ends the session this client holds: the server revokes it, and the client forgets it. */
    suspend fun signOut() {}

    /** Who hears when the session this client holds is renewed or lost; `null` for no one. */
    fun setSessionListener(listener: SessionListener?) {}

    companion object {
        val BEAN = AtomicRef<AuthenticationService>()
    }
}
