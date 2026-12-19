package br.com.wdc.store.api.client

import br.com.wdc.framework.api.ActionTransport

/**
 * The HTTP calls of the client to the server: the transport of its actions ([ActionTransport.send]). Every call
 * suspends while it waits for the network, on every platform: no thread is blocked. [BaseHttpTransport] does what is
 * common (the headers, the session's token); each platform only sends a request ([BaseHttpTransport.exchange]).
 *
 * The transport does not renew the session: an action refused for it comes back as such, and the presentation renews
 * it and repeats the action, the same inside the server and out of it.
 */
interface HttpTransport : ActionTransport {

    /** The token of the session, sent with each action that is not public. */
    var accessTokenSupplier: (() -> String?)?

    /**
     * Identifier of this client instance, sent on **all** calls (`X-Client-Id`): with the call's id, it is how the
     * server tells a copy of a write from another call when there is no signed-in user.
     */
    val clientId: String
}
