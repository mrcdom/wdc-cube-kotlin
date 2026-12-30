package br.com.wdc.framework.rest.security

import br.com.wdc.framework.api.server.ApiInvoker
import br.com.wdc.framework.domain.security.SecurityContext

/**
 * The caller of the actions' routes, as the pipeline holds it: the [user] the invoker's authenticator told of the
 * request's token ([ApiBearerAuthenticator]). Its [id] is the user's id, what the per-minute limit counts by; a user
 * without one has an empty id, and owns no task.
 */
class ApiPrincipal(val user: SecurityContext) : RestPrincipal {
    override val id: String = user.userId?.toString().orEmpty()
    override val roles: Set<String> get() = user.roles
}

/**
 * The authenticator of an API that serves actions: `Authorization: Bearer <token>` read as [BearerAuthenticator]
 * reads it, and the token handed to [invoker], whose registry's authenticator tells its user
 * ([ApiInvoker.callerOf]) — the same that tells it for the runner in the server's process, so a token becomes a
 * caller in one place. A token it does not know is refused; one it cannot find out (the data out of reach) fails as
 * an action would, with its `ApiException`.
 */
class ApiBearerAuthenticator(invoker: ApiInvoker) : Authenticator by BearerAuthenticator(
    resolve = { token -> invoker.callerOf(token)?.let(::ApiPrincipal) },
)
