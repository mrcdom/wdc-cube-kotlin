package br.com.wdc.framework.auth

/**
 * A user as the sign-in and the sessions see them, from the application ([AuthUsers]).
 *
 * @property id the user's id: what a session and a persistent sign-in refer to
 * @property login the login as it is kept (what the access token carries); the application finds a user by its key
 * ([br.com.wdc.framework.domain.security.LoginKey])
 * @property name the name the user goes by, as the session's answer greets them
 * @property verifier the user's SCRAM verifier ([br.com.wdc.framework.api.security.ScramVerifier]); `null` when the
 * user cannot sign in by password
 * @property roles the names of the roles the user holds now, as the application knows them
 * @property stamp what the user's sessions stand on, as one value that changes when the login, the roles or the
 * verifier do ([AuthUsers.stamp]): a persistent sign-in made for one stamp opens nothing once it changed. It never
 * leaves the server
 */
data class AuthUser(
    val id: Long,
    val login: String,
    val name: String,
    val verifier: String?,
    val roles: Set<String>,
    val stamp: String,
) {
    /** Whether [now], the user read again, is still what a session was made from. */
    internal fun sameAs(now: AuthUser?): Boolean =
        now != null && id == now.id && login == now.login && roles == now.roles && verifier == now.verifier &&
            stamp == now.stamp
}
