package br.com.wdc.store.api.impl

import br.com.wdc.framework.api.server.ApiInvoker
import br.com.wdc.framework.api.server.ApiRegistry
import br.com.wdc.store.api.StoreApi
import br.com.wdc.store.api.impl.product.ProductApiImpls
import br.com.wdc.store.api.impl.purchase.PurchaseApiImpls
import br.com.wdc.store.api.impl.session.AddressRateLimit
import br.com.wdc.store.api.impl.session.SessionApiImpls
import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.store.domain.StoreTransactions

/**
 * The implementations of every action of [StoreApi], none missing and none more. The caller is the signed-in user's
 * id. This is the only code through which the presenters reach the data: it picks what each answer reads, keeps
 * each read to the caller's rows, and caps what a request may ask for.
 */
object StoreApiImpls {

    /**
     * The implementations, checked against [StoreApi.ALL]. Each registry counts the sign-ins per client address on its
     * own ([AddressRateLimit]): a REST API makes its own ([newInvoker]), as each server instance has its own count.
     */
    fun registry(): ApiRegistry<StoreCaller> = ApiRegistry<StoreCaller>().apply {
        ProductApiImpls.register(this)
        PurchaseApiImpls.register(this)
        SessionApiImpls.register(this, AddressRateLimit(perMinute = { StoreConfig.authRequestsPerMinute }))
        requireExactly(StoreApi.ALL)
    }

    /**
     * An invoker of its own registry: a write in one transaction of the persistence's [StoreTransactions], the only
     * one it runs in — the REST route opens none —, so an action called over REST and one called inside the server
     * are one and the same. It reads the service on each write.
     */
    fun newInvoker(): ApiInvoker<StoreCaller> = ApiInvoker(registry()) { StoreTransactions.BEAN.getOrNull() }

    /**
     * The invoker of the actions called inside the server (a remote view's): one for the process. Its calls have no
     * client address, so the per-address count is never used.
     */
    val invoker: ApiInvoker<StoreCaller> by lazy { newInvoker() }
}
