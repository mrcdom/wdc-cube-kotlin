package br.com.wdc.store.presentation.presenter.open.login.calls

import br.com.wdc.framework.domain.exception.BusinessException
import br.com.wdc.store.domain.security.AuthenticationService
import br.com.wdc.store.domain.security.Scram
import br.com.wdc.store.presentation.presenter.open.login.structs.Subject

/**
 * Checks a user name and password, and gives who it is: the login. It is no action of the server: it is the sign-in
 * that gives the actions their caller.
 *
 * A SCRAM-SHA-256 exchange ([Scram]) with the authentication service: the password never leaves this process, and the
 * server must prove it holds the user's verifier. The sign-in answers who the user is (id and the name they go by), so
 * nothing else is read. The session the exchange makes is the client's from then on; where the service holds none
 * ([AuthenticationService.holdsSession] — the server's own process), it is ended as soon as it proved the password.
 * `null` when the credentials are wrong; too many failures for the user make it wait
 * ([br.com.wdc.framework.domain.exception.TooManyRequestsException]).
 */
class CredentialsCheck(private val userName: String, private val password: String) {

    suspend fun run(): Subject? {
        val authService = AuthenticationService.BEAN.getOrNull()
            ?: throw IllegalStateException("No authentication service: the sign-in needs one")
        val challenge = authService.challenge(userName)
        val response = Scram.current().respond(
            userName = userName,
            password = password,
            challenge = challenge,
        )
        val authResult = authService.login(
            userName = userName,
            proof = response.proof,
            nonce = challenge.nonce,
        ) ?: return null

        if (!response.serverIsAuthentic(authResult.serverSignature)) {
            authService.logout(authResult.refreshToken)
            throw BusinessException("The server could not prove it holds the user's credentials")
        }

        // In the server's own process (a remote view's presenters) the session only proved the password: nothing
        // will ever send its tokens, and the page is signed in as the user without it. Ended now, it does not stay
        // for as long as its refresh token would have lasted.
        if (!authService.holdsSession) authService.logout(authResult.refreshToken)
        return Subject().also {
            it.id = authResult.userId
            it.nickName = authResult.displayName
            it.stamp = authResult.userStamp
        }
    }
}
