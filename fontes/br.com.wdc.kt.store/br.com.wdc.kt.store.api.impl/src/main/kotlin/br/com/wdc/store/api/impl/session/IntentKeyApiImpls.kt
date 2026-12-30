package br.com.wdc.store.api.impl.session

import br.com.wdc.framework.api.server.ApiContext
import br.com.wdc.framework.api.server.ApiCall
import br.com.wdc.framework.api.server.ApiRegistry
import br.com.wdc.store.api.impl.StoreCaller
import br.com.wdc.store.api.session.IntentKeyQuery
import br.com.wdc.store.domain.security.IntentSignKeys

/**
 * The Store's own action of the session: the caller's key for signing the addresses of their web client
 * ([IntentKeyQuery]), from the keys the server installed ([IntentSignKeys.BEAN]). The framework's session actions
 * answer only who the user is; this one answers what only the Store's web clients use.
 */
internal object IntentKeyApiImpls {

    fun register(registry: ApiRegistry<StoreCaller>) = with(registry) {
        register(IntentKeyQuery, ::IntentKeyQueryImpl)
    }

    /** The caller's key, from the keys the server installed. */
    private class IntentKeyQueryImpl(context: ApiContext<StoreCaller>) :
        ApiCall<IntentKeyQuery, IntentKeyQuery.IntentKey> {

        private val userId = context.requireCaller().userId

        override suspend fun run(action: IntentKeyQuery): IntentKeyQuery.IntentKey {
            val keys = IntentSignKeys.BEAN.get() ?: error("No IntentSignKeys in IntentSignKeys.BEAN")
            return IntentKeyQuery.IntentKey(keys.of(userId))
        }
    }
}
