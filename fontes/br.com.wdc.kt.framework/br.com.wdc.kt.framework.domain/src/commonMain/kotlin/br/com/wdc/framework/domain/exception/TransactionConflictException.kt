package br.com.wdc.framework.domain.exception

/**
 * A copy of a call that can't be answered as the first one was: the first still runs past the wait, or was carried
 * out and its answer was not kept. The REST layer returns 409.
 */
open class TransactionConflictException(message: String) : RuntimeException(message)
