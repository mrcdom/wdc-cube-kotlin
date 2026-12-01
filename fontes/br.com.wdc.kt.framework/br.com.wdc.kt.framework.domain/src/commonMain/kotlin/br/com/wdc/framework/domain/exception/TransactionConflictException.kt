package br.com.wdc.framework.domain.exception

/** The operation conflicts with the state of a remote transaction — the REST layer returns 409. */
open class TransactionConflictException(message: String) : RuntimeException(message)

/**
 * Too many remote transactions open: the global cap (protects the connection pool), the cap per owner, or the user's
 * turn — whose begins wait a while, and past it are refused, with the seconds to wait. The REST layer returns 429.
 */
open class TransactionLimitExceededException(message: String, retryAfterSeconds: Long? = null) :
    TooManyRequestsException(message, retryAfterSeconds)
