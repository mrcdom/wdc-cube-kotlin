package br.com.wdc.framework.api.session

import br.com.wdc.framework.api.ActionContract

/**
 * The actions of signing in and of the session, at their fixed routes: `POST /auth/challenge`, `POST /auth/login`,
 * `POST /auth/resume`, `POST /auth/refresh`, `POST /auth/logout` and `GET /session`. An application lists them with
 * its own ([ALL]); `framework-auth` implements them on the server, and [UserSession] runs them on the client.
 */
object SessionApi {

    /** Every action of the subject, in the order an application lists them. */
    val ALL: List<ActionContract<*, *, *>> = listOf(
        SignInChallenge.Contract,
        SignIn.Contract,
        SessionResume.Contract,
        SessionRenew.Contract,
        SignOut.Contract,
        SessionQuery.Contract,
    )
}
