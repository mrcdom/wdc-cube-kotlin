package br.com.wdc.store.api.impl

import br.com.wdc.framework.api.server.ApiAuthenticator
import br.com.wdc.framework.api.server.ApiInvoker
import br.com.wdc.framework.api.server.ApiLocales
import br.com.wdc.framework.api.server.ApiRegistry
import br.com.wdc.framework.commons.util.Defer
import br.com.wdc.store.api.StoreApi
import br.com.wdc.store.api.impl.product.ProductApiImpls
import br.com.wdc.store.api.impl.purchase.PurchaseApiImpls
import br.com.wdc.framework.auth.api.SessionApiImpls
import br.com.wdc.store.api.impl.session.IntentKeyApiImpls
import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.store.domain.StoreTransactions
import br.com.wdc.store.i18n.Language
import br.com.wdc.framework.domain.security.AuthenticationService
import java.util.concurrent.atomic.AtomicReference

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
     * The registry of the running server, once [start] ran: the web server publishes its actions, and the
     * presentations that run in the same process run them through its [invoker].
     */
    val REGISTRY = AtomicReference<ApiRegistry?>(null)

    /**
     * Starts the store's actions in this process and keeps the registry in [REGISTRY]; [cleanUp] undoes it. The user
     * of an access token is the [AuthenticationService]'s ([AUTHENTICATOR]).
     */
    fun start(cleanUp: Defer): ApiRegistry {
        val registry = registry(AUTHENTICATOR)
        REGISTRY.set(registry)
        cleanUp.push { REGISTRY.compareAndSet(registry, null) }
        return registry
    }

    /**
     * A registry with every action of the store, started: it does exactly [StoreApi.ALL], for the users
     * [authenticator] tells. Each registry counts the sign-ins per client address on its own (the framework's
     * [SessionApiImpls]); the server has one, in [REGISTRY].
     */
    fun registry(authenticator: ApiAuthenticator): ApiRegistry = ApiRegistry(authenticator).apply {
        ProductApiImpls.register(this)
        PurchaseApiImpls.register(this)
        IntentKeyApiImpls.register(this)
        SessionApiImpls.register(this, signInsPerMinute = { StoreConfig.authRequestsPerMinute })
        requireExactly(StoreApi.ALL)
    }

    /**
     * The invoker of [registry]: a write runs in one transaction of the persistence's [StoreTransactions], the only
     * one it runs in — the REST route opens none —, so an action called over REST and one called inside the server
     * are one and the same. It reads the service on each write. The sign-ins are counted by the registry, so every
     * invoker of one registry shares its count.
     */
    fun invokerOf(registry: ApiRegistry): ApiInvoker =
        ApiInvoker(registry) { StoreTransactions.BEAN.get() }.apply {
            // an action reads the client's language among the catalog's, and its time zone, or the server's defaults
            locales = ApiLocales.of(Language.Default.tag, *Language.entries.map { it.tag }.toTypedArray())
        }

    /**
     * The invoker of the server's registry ([REGISTRY]): the REST API and the remote views call the actions through
     * it, so a client address has one count of sign-ins whichever way it comes. The server must have started
     * ([start]) by the time it is asked for.
     */
    val invoker: ApiInvoker
        get() = invokerOf(checkNotNull(REGISTRY.get()) { "The store's actions have not started" })
}
