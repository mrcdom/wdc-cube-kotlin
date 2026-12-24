package br.com.wdc.store.api.impl.session

import br.com.wdc.store.api.impl.StoreCaller
import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.server.ApiRegistry
import br.com.wdc.store.api.session.SessionQuery
import br.com.wdc.store.api.session.SessionRenew
import br.com.wdc.store.api.session.SessionResume
import br.com.wdc.store.api.session.SessionStructs
import br.com.wdc.store.api.session.SessionStructs.SessionUser
import br.com.wdc.store.domain.security.IntentSignKeys
import br.com.wdc.store.api.session.SessionStructs.SignedIn
import br.com.wdc.store.api.session.SignIn
import br.com.wdc.store.api.session.SignInChallenge
import br.com.wdc.store.api.session.SignOut
import br.com.wdc.framework.domain.security.AuthResult
import br.com.wdc.framework.domain.security.AuthenticationService
import br.com.wdc.store.domain.security.Role
import br.com.wdc.store.persistence.repository.user.UserRepositoryImpl

/**
 * The session's actions: signing in (challenge, then proof), resuming with a persistent token, renewing, signing out,
 * and who the session is for. The first five are public — there is no session yet, or it is the token itself —; the
 * writes run in no transaction of the invoker's (`ownTransactions`), because a refused sign-in must still count the
 * failure and spend the nonce. The sign-in's rules are the authentication service's ([AuthenticationService]); here
 * they become the action's answers and errors.
 */
internal object SessionApiImpls {

    /** Registers them, the sign-ins counted per client address in [addressLimit]. */
    fun register(registry: ApiRegistry<StoreCaller>, addressLimit: AddressRateLimit) = with(registry) {
        register(SignInChallenge, ownTransactions = true) { action ->
            addressLimit.check(clientAddress)
            val challenge = auth().challenge(required(action.userName, "userName", "who signs in"))
            SignInChallenge.Challenge(challenge.nonce, challenge.salt, challenge.iterations, challenge.expiresAt.toString())
        }
        register(SignIn, ownTransactions = true) { action ->
            addressLimit.check(clientAddress)
            val credentials = action.credentials
            val auth = auth()
            val keys = signKeysOf(auth) // before a session is opened: one opened and not handed out would stay
            // too many failures for the account: TooManyRequestsException, which the invoker answers with the seconds
            val result = auth.login(
                required(credentials.userName, "userName", CREDENTIALS), required(credentials.proof, "proof", CREDENTIALS),
                required(credentials.nonce, "nonce", CREDENTIALS),
                persistent = true,
            ) ?: throw invalidCredentials()
            signedIn(auth, keys, result)
        }
        register(SessionResume, ownTransactions = true) { action ->
            addressLimit.check(clientAddress)
            val auth = auth()
            val keys = signKeysOf(auth) // before a session is opened: one opened and not handed out would stay
            val result = auth.loginWithPersistentToken(required(action.token, "token", "the token")) ?: throw invalidCredentials()
            signedIn(auth, keys, result)
        }
        register(SessionRenew, ownTransactions = true) { action ->
            addressLimit.check(clientAddress)
            val auth = auth()
            val keys = signKeysOf(auth) // before a session is opened: one opened and not handed out would stay
            val result = auth.refresh(required(action.token, "token", "the token")) ?: throw invalidCredentials()
            signedIn(auth, keys, result)
        }
        register(SignOut, ownTransactions = true) { action ->
            auth().logout(action.refreshToken, action.persistentToken)
        }
        register(SessionQuery) {
            userOf(requireCaller().userId) ?: throw ApiException(Api.Error.SESSION_EXPIRED)
        }
    }

    private fun auth(): AuthenticationService = AuthenticationService.BEAN.get()

    /** The Store's sign-in service keeps the users' address-signing keys too: the same one, so they never part. */
    private fun signKeysOf(auth: AuthenticationService): IntentSignKeys =
        auth as? IntentSignKeys ?: error("the Store's authentication service keeps the address-signing keys too (IntentSignKeys)")

    /**
     * The session [result] opened, with who it is for as the user is now. A sign-in with the password also gets a
     * persistent token and the server's signature. A user gone meanwhile has no session: it is ended at once.
     */
    private suspend fun signedIn(auth: AuthenticationService, keys: IntentSignKeys, result: AuthResult): SignedIn {
        val user = UserRepositoryImpl.findById(result.userId)
        if (user == null) {
            auth.logout(result.refreshToken, result.persistentToken)
            throw invalidCredentials()
        }
        return SignedIn(
            user = sessionUserOf(user.id!!, user.name, user.roles),
            accessToken = result.accessToken,
            refreshToken = result.refreshToken,
            expiresAt = result.expiresAt.toString(),
            intentSignKey = keys.of(result.userId),
            serverSignature = result.serverSignature.ifEmpty { null },
            persistentToken = result.persistentToken,
        )
    }

    private fun userOf(userId: Long): SessionUser? =
        UserRepositoryImpl.findById(userId)?.let { sessionUserOf(it.id!!, it.name, it.roles) }

    private fun sessionUserOf(id: Long, name: String?, roles: String?) =
        SessionUser(id, name.orEmpty(), Role.names(Role.parse(roles)).sorted())

    private fun invalidCredentials() = ApiException(SessionStructs.Error.INVALID_CREDENTIALS)

    /** [value], which the request must have: blank, it is refused naming the field and [what] it belongs to. */
    private fun required(value: String, name: String, what: String): String =
        value.ifBlank { throw ApiException(Api.Error.INVALID_INPUT, "The field '$name' of $what is required") }

    private const val CREDENTIALS = "the credentials"
}
