package br.com.wdc.store.domain.security

import br.com.wdc.framework.commons.serialization.Externalizable

/** The identity of an authenticated session: the user and the names of their roles. */
interface SecurityContext : Externalizable {

    val userId: Long?

    val userName: String?

    /** The names of the user's roles ([Role]). */
    val roles: Set<String>
}
