package br.com.wdc.store.api.impl

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.server.ApiContext

/**
 * The id of the signed-in user a Store action runs for: the user the session's token names, told by the registry's
 * authenticator (the `AuthenticationService`'s, [StoreApiImpls.start]), never by the request. Without a user, or for one the session names
 * by no id, [Api.Error.SESSION_EXPIRED]: a Store action reads and writes a user's rows, and such a user has none.
 * Changing a user's roles ends their sessions, so the session's roles ([ApiContext.requireRole]) are the user's.
 */
internal fun ApiContext.requireUserId(): Long = requireUser().userId ?: throw ApiException(Api.Error.SESSION_EXPIRED)
