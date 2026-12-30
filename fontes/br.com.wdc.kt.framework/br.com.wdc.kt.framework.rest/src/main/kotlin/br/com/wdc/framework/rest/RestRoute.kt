package br.com.wdc.framework.rest

import br.com.wdc.framework.rest.openapi.OperationDoc
import br.com.wdc.framework.rest.security.AccessRule

/** A route's handler. The returned value is the response (see [RestCall]). */
typealias RestHandler = suspend (RestCall) -> Any?

/**
 * A registered route: verb, path template in Javalin's format (`/user/{id}`, `/files/<path>`) and what
 * surrounds the handler.
 */
class RestRoute internal constructor(
    val method: String,
    val path: String,
    /** The route's rule, combined with the path's (public or the default). `null` = only the path's. */
    val rule: AccessRule?,
    /** The route is public even outside the list of public routes. */
    val public: Boolean,
    /** The handler runs in the request transaction (see `RestTransactions`). */
    val transactional: Boolean,
    docOf: () -> OperationDoc?,
    /** Left out of the OpenAPI description. */
    val hidden: Boolean,
    internal val handler: RestHandler,
) {
    /**
     * The route's OpenAPI operation, made when first read — when the document is made, once the whole API is
     * configured —, so a description may depend on what the API set up after the route (its security, say).
     */
    val doc: OperationDoc? by lazy(docOf)

    /**
     * The credential is not read: the call goes as anonymous, whatever it carries. A public action's route, so a call
     * it never needs a user for neither depends on the token being resolved (the database, say) nor is told apart by
     * it.
     */
    internal var anonymous: Boolean = false

    /**
     * The call counts in the caller's per-minute limit before the handler runs. A route that counts only some of its
     * calls turns it off and counts those itself ([RestCall.countInTheLimit]): a look at the caller's own task.
     */
    internal var counted: Boolean = true

    override fun toString(): String = "$method $path"
}
