package br.com.wdc.store.api.client

import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.HttpActionRunner
import br.com.wdc.store.domain.security.CryptoProvider

/** How a client app reaches the server: by its actions, over HTTP. */
object StoreApiClient {

    /**
     * Answers the runner of the server's actions over [transport] ([HttpActionRunner]), which the app holds; each
     * call that is not public carries the token [accessToken] gives then — the app's session's. [cryptoProvider] is
     * the platform's hashing, which the sign-in proof needs.
     */
    fun connect(transport: HttpTransport, cryptoProvider: CryptoProvider, accessToken: () -> String?): ActionRunner {
        CryptoProvider.BEAN.set(cryptoProvider)
        transport.accessTokenSupplier = accessToken
        return HttpActionRunner(transport)
    }
}
