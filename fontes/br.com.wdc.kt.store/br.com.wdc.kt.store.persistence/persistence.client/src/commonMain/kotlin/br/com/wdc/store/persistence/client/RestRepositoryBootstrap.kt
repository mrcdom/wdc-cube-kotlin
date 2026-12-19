package br.com.wdc.store.persistence.client

import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.HttpActionRunner
import br.com.wdc.store.domain.StoreTransactions
import br.com.wdc.store.domain.product.ProductRepository
import br.com.wdc.store.domain.purchaseitem.PurchaseItemRepository
import br.com.wdc.store.domain.purchase.PurchaseRepository
import br.com.wdc.store.domain.user.UserRepository
import br.com.wdc.store.domain.security.CryptoProvider

object RestRepositoryBootstrap {

    /**
     * Installs the client's persistence over [config]'s transport, and answers the runner of the server's actions over
     * the same transport: the app the client makes holds it ([HttpActionRunner]). Each call that is not public carries
     * the token [accessToken] gives then: the app's session's.
     */
    fun initialize(config: RestConfig, cryptoProvider: CryptoProvider, accessToken: () -> String?): ActionRunner {
        CryptoProvider.BEAN.set(cryptoProvider)
        config.transport.accessTokenSupplier = accessToken
        UserRepository.BEAN.set(HttpUserRepository(config.transport))
        ProductRepository.BEAN.set(HttpProductRepository(config.transport))
        PurchaseRepository.BEAN.set(HttpPurchaseRepository(config.transport))
        PurchaseItemRepository.BEAN.set(HttpPurchaseItemRepository(config.transport))
        // use cases demarcate the transaction on the server, over REST
        StoreTransactions.BEAN.set(RestTransactionService(config.transport))
        return HttpActionRunner(config.transport)
    }

    fun release() {
        StoreTransactions.BEAN.set(null)
        UserRepository.BEAN.set(null)
        ProductRepository.BEAN.set(null)
        PurchaseRepository.BEAN.set(null)
        PurchaseItemRepository.BEAN.set(null)
    }
}
