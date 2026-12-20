package br.com.wdc.framework.api.server

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException

/**
 * A caller that holds roles: what an application's model of its signed-in user implements for its actions to check
 * who may run them ([requireRole]). A role is only a name; what it allows is what the actions that name it do.
 */
interface ApiCaller {

    /** The names of the caller's roles, as its session says. */
    val roles: Set<String>
}

/**
 * The caller, who must hold one of [roles]: [Api.Error.SESSION_EXPIRED] when there is none, [Api.Error.FORBIDDEN] when
 * it holds none of them.
 *
 * An action for some roles checks them first, before reading anything: a caller who may not run it learns nothing
 * about the data either (a row that does not exist is a refusal, not a "not found").
 */
fun <P : ApiCaller> ApiContext<P>.requireRole(roles: Collection<String>): P {
    val caller = requireCaller()
    if (roles.none { it in caller.roles }) {
        throw ApiException(Api.Error.FORBIDDEN)
    }
    return caller
}
