package br.com.wdc.store.api.client

import br.com.wdc.framework.api.ActionTransport

/**
 * The HTTP calls of the client to the server: the transport of its actions ([ActionTransport.send]). Every call
 * suspends while it waits for the network, on every platform: no thread is blocked. [BaseHttpTransport] does what is
 * common (the headers, the call's token); each platform only sends a request ([BaseHttpTransport.exchange]).
 *
 * The transport holds no session: it sends the token the runner puts in the call
 * ([br.com.wdc.framework.api.ActionCall.accessToken]), and the runner renews a token refused as expired
 * ([br.com.wdc.framework.api.HttpActionRunner]).
 */
interface HttpTransport : ActionTransport {

    /**
     * Identifier of this client instance, sent on **all** calls (`X-Client-Id`): with the call's id, it is how the
     * server tells a copy of a write from another call when there is no signed-in user.
     */
    val clientId: String
}
