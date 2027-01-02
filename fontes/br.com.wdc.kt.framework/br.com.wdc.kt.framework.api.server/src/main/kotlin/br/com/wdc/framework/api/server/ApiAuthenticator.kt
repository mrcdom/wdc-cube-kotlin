package br.com.wdc.framework.api.server

import br.com.wdc.framework.domain.security.SecurityContext

/**
 * What tells the user of an access token: the one place where a token becomes a caller. The registry is given one
 * ([ApiRegistry]), and its invoker asks it ([ApiInvoker.callerOf]) for every call, over REST and in the server's
 * process alike.
 */
fun interface ApiAuthenticator {

    /** The user of [accessToken]; `null` when it is unknown, expired, or its session ended. */
    fun resolve(accessToken: String): SecurityContext?
}
