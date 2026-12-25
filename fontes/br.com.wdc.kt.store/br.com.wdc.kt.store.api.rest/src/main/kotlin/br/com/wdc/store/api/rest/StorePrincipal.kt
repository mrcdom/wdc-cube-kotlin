package br.com.wdc.store.api.rest

import br.com.wdc.framework.rest.security.RestPrincipal
import br.com.wdc.framework.domain.security.SecurityContext

/** The authenticated caller: the [SecurityContext] the token resolves to, with the names of the user's roles. */
class StorePrincipal(val context: SecurityContext) : RestPrincipal {
    override val id: String = context.userId.toString()
    override val roles: Set<String> get() = context.roles
}
