package br.com.wdc.framework.domain.security

import br.com.wdc.framework.commons.util.AtomicRef

/**
 * Signs users in and keeps their sessions, on the server. The clients reach it through the application's session
 * actions, never directly.
 *
 * The sign-in is a SCRAM-SHA-256 exchange (`Scram` of `framework-api`): [challenge] gives a single-use nonce and the
 * parameters of the user's verifier, the client answers with its proof ([login]), and the server proves back, with
 * its signature, that it holds the verifier.
 */
interface AuthenticationService {

    /** Starts [userName]'s sign-in: a single-use nonce and the parameters of the user's verifier (SCRAM). */
    suspend fun challenge(userName: String): ChallengeResult

    /**
     * Ends the sign-in: [proof] is the client's SCRAM proof (Base64) for the [nonce] of a [challenge] made for
     * [userName]. `null` when the proof is wrong, the nonce is unknown, expired or someone else's, or the user does not
     * exist — the same answer for all. Too many failures for a user make it wait:
     * [br.com.wdc.framework.domain.exception.TooManyRequestsException], with the seconds to wait.
     *
     * With [persistent], the result also carries a persistent token ([AuthResult.persistentToken]), for the client to
     * keep between runs and sign the user in again with ([loginWithPersistentToken]): it stands for the user as they
     * were when the proof was checked.
     */
    suspend fun login(userName: String, proof: String, nonce: String, persistent: Boolean = false): AuthResult?

    suspend fun refresh(refreshToken: String): AuthResult?

    /**
     * Ends the session of [refreshToken] and, when given, the persistent sign-in of [persistentToken]: neither opens
     * anything after. Either may be one the server no longer knows.
     */
    suspend fun logout(refreshToken: String?, persistentToken: String? = null)

    fun resolveToken(jwtToken: String): SecurityContext?

    /**
     * Ends every session of the user, on every server instance, so that no token decides with what the user no longer
     * is: called when the user's roles, login or password change, and when the user is deleted. The user's persistent
     * sign-ins end too. What is signed in as the user on a server — a remote view, whose presenters run there — is
     * told to check its session, once the change is committed. A service that keeps no sessions has none to end.
     */
    suspend fun endSessionsOf(userId: Long) {}

    /**
     * Opens a new session with a persistent token ([login] with `persistent`); `null` when the token is not one, has
     * expired or was signed out, or the user's login, roles or password changed since it was given — the same answer
     * for all.
     */
    suspend fun loginWithPersistentToken(token: String): AuthResult?

    companion object {
        val BEAN = AtomicRef<AuthenticationService>()
    }
}
