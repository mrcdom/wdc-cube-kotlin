package br.com.wdc.store.api.impl

import br.com.wdc.framework.api.server.ApiInvoker
import br.com.wdc.framework.api.server.ApiRegistry
import br.com.wdc.store.api.StoreApi
import br.com.wdc.store.api.impl.product.ProductApiImpls
import br.com.wdc.store.api.impl.purchase.PurchaseApiImpls
import br.com.wdc.store.domain.StoreTransactions

/**
 * The implementations of every action of [StoreApi], none missing and none more. The caller is the signed-in user's
 * id. This is the only code through which the presenters reach the data: it picks what each answer reads, keeps
 * each read to the caller's rows, and caps what a request may ask for.
 */
object StoreApiImpls {

    /** The implementations, checked against [StoreApi.ALL]. */
    fun registry(): ApiRegistry<Long> = ApiRegistry<Long>().apply {
        ProductApiImpls.register(this)
        PurchaseApiImpls.register(this)
        requireExactly(StoreApi.ALL)
    }

    /**
     * Runs the actions: a write in one transaction of the persistence's [StoreTransactions] — the same service the
     * REST API's writes use, so an action called over REST and one called inside the server are one and the same.
     * One for the process: it holds no state of its own, and reads the service on each write.
     */
    val invoker: ApiInvoker<Long> by lazy { ApiInvoker(registry()) { StoreTransactions.BEAN.getOrNull() } }
}
