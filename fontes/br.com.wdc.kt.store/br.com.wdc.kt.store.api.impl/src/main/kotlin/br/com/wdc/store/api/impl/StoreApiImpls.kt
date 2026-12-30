package br.com.wdc.store.api.impl

import br.com.wdc.framework.api.server.ApiAuthenticator
import br.com.wdc.framework.api.server.ApiInvoker
import br.com.wdc.framework.api.server.ApiLocales
import br.com.wdc.framework.api.server.ApiRegistry
import br.com.wdc.store.api.StoreApi
import br.com.wdc.store.api.impl.product.ProductApiImpls
import br.com.wdc.store.api.impl.purchase.PurchaseApiImpls
import br.com.wdc.framework.auth.api.SessionApiImpls
import br.com.wdc.store.api.impl.session.IntentKeyApiImpls
import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.store.domain.StoreTransactions
import br.com.wdc.store.i18n.Language
import br.com.wdc.framework.domain.security.AuthenticationService

/**
 * The implementations of every action of [StoreApi], none missing and none more. The caller is the user the session's
 * token names ([AUTHENTICATOR]), the same over REST and in the process. This is the only code through which the presenters reach the data: it picks what each answer reads, keeps
 * each read to the caller's rows, and caps what a request may ask for.
 */
object StoreApiImpls {

    /**
     * Who an access token names: the user the [AuthenticationService] the server installed resolves it to; no one
     * before one is installed. The one place where a token becomes a caller, for the REST routes and the remote views
     * alike.
     */
    val AUTHENTICATOR: ApiAuthenticator = ApiAuthenticator { token -> AuthenticationService.BEAN.getOrNull()?.resolveToken(token) }

    /**
     * The implementations, checked against [StoreApi.ALL], for the users [authenticator] tells. Each registry counts
     * the sign-ins per client address on its own (the framework's [SessionApiImpls]); the server has one, in
     * [invoker].
     */
    fun registry(authenticator: ApiAuthenticator = AUTHENTICATOR): ApiRegistry = ApiRegistry(authenticator).apply {
        ProductApiImpls.register(this)
        PurchaseApiImpls.register(this)
        IntentKeyApiImpls.register(this)
        SessionApiImpls.register(this, signInsPerMinute = { StoreConfig.authRequestsPerMinute })
        requireExactly(StoreApi.ALL)
    }

    /**
     * An invoker of its own registry, with its own count of sign-ins per address. A write runs in one transaction of
     * the persistence's [StoreTransactions], the only one it runs in — the REST route opens none —, so an action called
     * over REST and one called inside the server are one and the same. It reads the service on each write. A test
     * may give the users of its own [authenticator].
     */
    fun newInvoker(authenticator: ApiAuthenticator = AUTHENTICATOR): ApiInvoker =
        ApiInvoker(registry(authenticator)) { StoreTransactions.BEAN.get() }.apply {
            // an action reads the client's language among the catalog's, and its time zone, or the server's defaults
            locales = ApiLocales.of(Language.Default.tag, *Language.entries.map { it.tag }.toTypedArray())
        }

    /**
     * The server's invoker, one for the process: the REST API and the remote views call the actions through it, so a
     * client address has one count of sign-ins whichever way it comes. A test server may serve one of its own
     * ([newInvoker]), to count from zero.
     */
    val invoker: ApiInvoker by lazy { newInvoker() }
}
