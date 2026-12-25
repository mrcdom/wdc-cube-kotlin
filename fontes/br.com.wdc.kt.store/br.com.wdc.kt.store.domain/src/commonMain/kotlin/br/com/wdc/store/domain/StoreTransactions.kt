package br.com.wdc.store.domain

import br.com.wdc.framework.commons.util.AtomicRef
import br.com.wdc.framework.domain.transaction.TransactionService

/**
 * Holder of the Store application's [TransactionService].
 *
 * Filled by the server's composition root, with the JDBC implementation bound to the module's DataSource. It may be
 * empty only where nothing writes through the actions (tests without persistence): the actions' invoker requires it, so
 * a write never runs outside a transaction because none was given.
 */
object StoreTransactions {
    val BEAN = AtomicRef<TransactionService>()
}
