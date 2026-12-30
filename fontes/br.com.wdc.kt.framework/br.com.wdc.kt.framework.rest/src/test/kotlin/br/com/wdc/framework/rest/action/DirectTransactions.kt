package br.com.wdc.framework.rest.action

import br.com.wdc.framework.domain.transaction.TransactionContext
import br.com.wdc.framework.domain.transaction.TransactionService

/** A transaction service with no store behind it: the work runs as it is. */
internal object DirectTransactions : TransactionService {

    private val context = object : TransactionContext {
        override fun setRollbackOnly() {}
        override fun isRollbackOnly() = false
        override fun isActive() = true
    }

    override suspend fun <T> required(work: suspend (TransactionContext) -> T): T = work(context)
    override suspend fun <T> requiresNew(work: suspend (TransactionContext) -> T): T = work(context)
    override suspend fun <T> mandatory(work: suspend (TransactionContext) -> T): T = work(context)
    override suspend fun <T> supports(work: suspend (TransactionContext) -> T): T = work(context)
    override suspend fun <T> notSupported(work: suspend (TransactionContext) -> T): T = work(context)
    override suspend fun <T> never(work: suspend (TransactionContext) -> T): T = work(context)
    override suspend fun afterCommit(task: suspend () -> Unit) = task()
}
