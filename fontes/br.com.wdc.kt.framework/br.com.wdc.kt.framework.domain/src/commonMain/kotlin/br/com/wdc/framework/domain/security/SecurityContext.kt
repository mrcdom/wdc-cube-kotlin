package br.com.wdc.framework.domain.security

import br.com.wdc.framework.commons.serialization.Externalizable

/**
 * The identity of an authenticated session: the user and the names of their roles. The server resolves it from the
 * session's access token ([AuthenticationService.resolveToken]).
 */
interface SecurityContext : Externalizable {

    val userId: Long?

    val userName: String?

    /** The names of the user's roles: what an action for some roles checks (`requireRole`). */
    val roles: Set<String>
}
