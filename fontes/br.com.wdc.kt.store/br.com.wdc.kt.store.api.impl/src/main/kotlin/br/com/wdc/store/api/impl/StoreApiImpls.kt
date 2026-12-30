package br.com.wdc.store.api.impl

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

/**
 * The implementations of every action of [StoreApi], none missing and none more. The caller is the signed-in user's
 * id. This is the only code through which the presenters reach the data: it picks what each answer reads, keeps
 * each read to the caller's rows, and caps what a request may ask for.
 */
object StoreApiImpls {

    /**
     * The implementations, checked against [StoreApi.ALL]. Each registry counts the sign-ins per client address on its
     * own (the framework's [SessionApiImpls]); the server has one, in [invoker].
     */
    fun registry(): ApiRegistry<StoreCaller> = ApiRegistry<StoreCaller>().apply {
        ProductApiImpls.register(this)
        PurchaseApiImpls.register(this)
        IntentKeyApiImpls.register(this)
        SessionApiImpls.register(this, signInsPerMinute = { StoreConfig.authRequestsPerMinute }) { it.userId }
        requireExactly(StoreApi.ALL)
    }

    /**
     * An invoker of its own registry, with its own count of sign-ins per address. A write runs in one transaction of
     * the persistence's [StoreTransactions], the only one it runs in — the REST route opens none —, so an action called
     * over REST and one called inside the server are one and the same. It reads the service on each write.
     */
    fun newInvoker(): ApiInvoker<StoreCaller> = ApiInvoker(registry()) { StoreTransactions.BEAN.get() }.apply {
        // an action reads the client's language among the catalog's, and its time zone, or the server's defaults
        locales = ApiLocales.of(Language.Default.tag, *Language.entries.map { it.tag }.toTypedArray())
    }

    /**
     * The server's invoker, one for the process: the REST API and the remote views call the actions through it, so a
     * client address has one count of sign-ins whichever way it comes. A test server may serve one of its own
     * ([newInvoker]), to count from zero.
     */
    val invoker: ApiInvoker<StoreCaller> by lazy { newInvoker() }
}
