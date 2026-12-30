package br.com.wdc.store.api.client

import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.ApiSession
import br.com.wdc.framework.api.ApiTransport
import br.com.wdc.framework.api.HttpActionRunner
import br.com.wdc.framework.api.SessionTransport
import br.com.wdc.framework.api.security.CryptoProvider
import br.com.wdc.framework.commons.locale.ClientLocale

/** How a client app reaches the server: by its actions, over HTTP. */
object StoreApiClient {

    /**
     * Answers the runner of the server's actions over [transport] — the platform's HTTP client — ([HttpActionRunner]),
     * which the app holds. Its calls go through a [SessionTransport]: each call that is not public carries the token
     * of the session [session] gives then — the app's — and one refused as expired is renewed by it once; each names
     * the app's client, by an id of its own, and tells the language and time zone [locale] gives then — the app's
     * client's. [cryptoProvider] is the platform's hashing, which the sign-in proof needs.
     */
    fun connect(
        transport: ApiTransport,
        cryptoProvider: CryptoProvider,
        session: () -> ApiSession,
        locale: () -> ClientLocale = { ClientLocale.UNKNOWN },
    ): ActionRunner {
        CryptoProvider.BEAN.set(cryptoProvider)
        return HttpActionRunner(SessionTransport(transport, session, locale = locale))
    }
}
