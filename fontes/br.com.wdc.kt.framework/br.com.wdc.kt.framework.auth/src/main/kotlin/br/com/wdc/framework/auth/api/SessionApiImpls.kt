package br.com.wdc.framework.auth.api

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.Codecs
import br.com.wdc.framework.api.server.ApiRegistry
import br.com.wdc.framework.api.session.SessionQuery
import br.com.wdc.framework.api.session.SessionRenew
import br.com.wdc.framework.api.session.SessionResume
import br.com.wdc.framework.api.session.SessionStructs
import br.com.wdc.framework.api.session.SessionStructs.SessionUser
import br.com.wdc.framework.api.session.SessionStructs.SignedIn
import br.com.wdc.framework.api.session.SignIn
import br.com.wdc.framework.api.session.SignInChallenge
import br.com.wdc.framework.api.session.SignOut
import br.com.wdc.framework.auth.AuthUser
import br.com.wdc.framework.auth.AuthenticationServiceImpl
import br.com.wdc.framework.domain.security.AuthenticationService

/**
 * The implementation of each action of the session and sign-in subject ([br.com.wdc.framework.api.session.SessionApi.ALL]):
 * signing in (challenge, then proof), resuming with a persistent token, renewing, signing out, and who the session is
 * for. They run over the [AuthenticationServiceImpl] the host installs in [AuthenticationService.BEAN]: a session
 * that starts or is renewed greets the user as the service read them last, and who a session is for comes from its
 * users.
 *
 * The first five are public — there is no session yet, or it is the token itself —; their writes run in no transaction
 * of the invoker's (`ownTransactions`), because a refused sign-in must still count the failure and spend the nonce.
 */
object SessionApiImpls {

    /**
     * Registers each action of the subject in [registry]. The sign-ins of this registry count the calls per client
     * address on their own ([AddressRateLimit]).
     *
     * @param signInsPerMinute the sign-in calls one client address may make per minute, read on each call; `0` or
     * less: no limit
     * @param userIdOf the user a caller of the application stands for, for the session's query
     */
    fun <P : Any> register(registry: ApiRegistry<P>, signInsPerMinute: () -> Int, userIdOf: (P) -> Long) = with(registry) {
        val addressLimit = AddressRateLimit(signInsPerMinute)
        register(SignInChallenge, ownTransactions = true) { action ->
            addressLimit.check(clientAddress)
            val challenge = installed().challenge(required(action.userName, "userName", "who signs in"))
            SignInChallenge.Challenge(challenge.nonce, challenge.salt, challenge.iterations, challenge.expiresAt.toString())
        }
        register(SignIn, ownTransactions = true) { action ->
            addressLimit.check(clientAddress)
            val credentials = action.credentials
            // too many failures for the account: TooManyRequestsException, which the invoker answers with the seconds;
            // the client keeps the user signed in: the persistent token is made for what the proof was checked against
            signedIn(
                service().signIn(
                    required(credentials.userName, "userName", CREDENTIALS),
                    required(credentials.proof, "proof", CREDENTIALS),
                    required(credentials.nonce, "nonce", CREDENTIALS),
                    persistent = true,
                ),
            )
        }
        register(SessionResume, ownTransactions = true) { action ->
            addressLimit.check(clientAddress)
            signedIn(service().resume(required(action.token, "token", "the token")))
        }
        register(SessionRenew, ownTransactions = true) { action ->
            addressLimit.check(clientAddress)
            signedIn(service().renew(required(action.token, "token", "the token")))
        }
        register(SignOut, ownTransactions = true) { action ->
            installed().logout(action.refreshToken, action.persistentToken)
        }
        register(SessionQuery) {
            userOf(userIdOf(requireCaller())) ?: throw ApiException(Api.Error.SESSION_EXPIRED)
        }
    }

    /**
     * The service the host installed ([AuthenticationService.BEAN]), by its interface, for what opens no session (the
     * challenge, the sign-out): a host may wrap this module's (a test that makes the users unreadable does), and they
     * still go through the wrapper.
     */
    private fun installed(): AuthenticationService =
        AuthenticationService.BEAN.get() ?: error("No AuthenticationService in AuthenticationService.BEAN")

    /**
     * The service the host installed, which must be this module's for what opens a session or reads who it is for:
     * the session it starts carries the user it read, and who a session is for is read from its users. A service that
     * is not it is refused before any session opens, so one opened and not handed out never stays.
     */
    private fun service(): AuthenticationServiceImpl =
        AuthenticationService.BEAN.get() as? AuthenticationServiceImpl
            ?: error("No AuthenticationServiceImpl in AuthenticationService.BEAN")

    /** The user as the screens greet them, read now; `null` when there is no such user. */
    private fun userOf(userId: Long): SessionUser? = service().users.byId(userId)?.let { userOf(it) }

    /** The user as the screens greet them, their roles sorted. */
    private fun userOf(user: AuthUser): SessionUser = SessionUser(user.id, user.name, user.roles.sorted())

    /**
     * The answer for a session that started or was renewed, greeting the user the service read last: a change of the
     * user committed since ends the session, so it is not read again. A sign-in with the password also gets a
     * persistent token and the server's signature.
     */
    private fun signedIn(started: AuthenticationServiceImpl.Started?): SignedIn {
        if (started == null) throw invalidCredentials()
        val result = started.result
        return SignedIn(
            user = userOf(started.user),
            accessToken = result.accessToken,
            refreshToken = result.refreshToken,
            expiresAt = result.expiresAt.toString(),
            serverSignature = result.serverSignature.ifEmpty { null },
            persistentToken = result.persistentToken,
        )
    }

    private fun invalidCredentials() = ApiException(SessionStructs.Error.INVALID_CREDENTIALS)

    /** [value], which the request must have, for a caller in the same process that no codec read. */
    private fun required(value: String, name: String, what: String): String = Codecs.required(value, name, what)

    private const val CREDENTIALS = "the credentials"
}
