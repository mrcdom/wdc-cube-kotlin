package br.com.wdc.store.api.impl

import br.com.wdc.framework.api.server.ApiCaller
import br.com.wdc.framework.domain.security.SecurityContext

/**
 * Whom a Store action runs for: the signed-in user, and the names of their roles, as the session says. The server
 * resolves it from the session, over REST from the access token and in the process from the application's session;
 * never from the request. Changing a user's roles ends their sessions, so the session's roles are the user's.
 */
data class StoreCaller(val userId: Long, override val roles: Set<String>) : ApiCaller {

    companion object {
        /** The caller a session's context names; `null` without one. */
        fun of(context: SecurityContext?): StoreCaller? = context?.userId?.let { StoreCaller(it, context.roles) }
    }
}
