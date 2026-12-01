package br.com.wdc.framework.persistence.transaction

/**
 * Operational parameters of [RemoteTransactionCoordinatorImpl], configurable externally.
 *
 * @property idleTimeoutMs      maximum idle time before a remote transaction is rolled back and removed
 * @property maxLifetimeMs      **absolute** lifetime since opening: past it the transaction is rolled back even
 *                              if active, preventing a client that "pings" before each idle timeout from
 *                              holding a connection indefinitely
 * @property outcomeRetentionMs window in which the outcome of a finished transaction is remembered, to make
 *                              commit/rollback idempotent
 * @property maxOpen            global cap of open remote transactions (each one holds a connection): keep it under
 *                              the pool's size, for the rest of the system ([fromConfig] derives it from the pool)
 * @property maxOpenPerOwner    cap of open remote transactions per quota key, those beside another included — it
 *                              bounds a chain of `requiresNew`
 * @property reapIntervalMs     interval of the periodic sweep of expired transactions
 *                              ([RemoteTransactionCoordinatorImpl.startReaper])
 * @property maxOpenPerPrincipal transactions of its own a quota key (a user) may have open at once; the next begin
 *                              waits its turn
 * @property maxQueuedPerPrincipal begins of one quota key that may wait for a turn at once; past them, a begin is
 *                              refused (429)
 * @property queueWaitMs        how long a begin waits for its turn before it is refused (429)
 * @property maxNestedPerTransaction transactions beside an open one (`requiresNew`) it may have open at once
 * @property maxRetainedOutcomes rollbacks of ids never begun recorded at most (within the retention): past it, such
 *                              a rollback answers the id as unknown
 */
data class RemoteTransactionOptions(
    val idleTimeoutMs: Long = DEFAULT_IDLE_TIMEOUT_MS,
    val maxLifetimeMs: Long = DEFAULT_MAX_LIFETIME_MS,
    val outcomeRetentionMs: Long = DEFAULT_OUTCOME_RETENTION_MS,
    val maxOpen: Int = DEFAULT_MAX_OPEN,
    val maxOpenPerOwner: Int = DEFAULT_MAX_OPEN_PER_OWNER,
    val reapIntervalMs: Long = DEFAULT_REAP_INTERVAL_MS,
    val maxOpenPerPrincipal: Int = DEFAULT_MAX_OPEN_PER_PRINCIPAL,
    val maxQueuedPerPrincipal: Int = DEFAULT_MAX_QUEUED_PER_PRINCIPAL,
    val queueWaitMs: Long = DEFAULT_QUEUE_WAIT_MS,
    val maxNestedPerTransaction: Int = DEFAULT_MAX_NESTED_PER_TRANSACTION,
    val maxRetainedOutcomes: Int = DEFAULT_MAX_RETAINED_OUTCOMES,
) {
    companion object {
        const val DEFAULT_IDLE_TIMEOUT_MS = 5_000L
        const val DEFAULT_MAX_LIFETIME_MS = 30_000L
        const val DEFAULT_OUTCOME_RETENTION_MS = 300_000L
        /** The default pool ([DEFAULT_POOL_SIZE]) less the reserve ([DEFAULT_RESERVED_CONNECTIONS]). */
        const val DEFAULT_MAX_OPEN = 10

        /** One of its own and a short chain of `requiresNew` beside it. */
        const val DEFAULT_MAX_OPEN_PER_OWNER = 4
        const val DEFAULT_REAP_INTERVAL_MS = 1_000L
        const val DEFAULT_MAX_OPEN_PER_PRINCIPAL = 1
        const val DEFAULT_MAX_QUEUED_PER_PRINCIPAL = 4
        const val DEFAULT_QUEUE_WAIT_MS = 10_000L
        const val DEFAULT_MAX_NESTED_PER_TRANSACTION = 1
        const val DEFAULT_MAX_RETAINED_OUTCOMES = 10_000

        /** Connections of the pool the remote transactions leave to everything else, when `maxOpen` is not set. */
        const val DEFAULT_RESERVED_CONNECTIONS = 10

        /** The pool size assumed when `database.pool.maxSize` is not set. */
        const val DEFAULT_POOL_SIZE = 20

        /** All parameters at their defaults. */
        fun defaults(): RemoteTransactionOptions = RemoteTransactionOptions()

        /**
         * Reads from the configuration under `<prefix>database.remoteTransaction.*`; durations in **seconds**
         * (like `database.pool.connectionTimeoutSeconds`). Missing key → default, except `maxOpen`: without it, the
         * pool's size (`<prefix>database.pool.maxSize`) less `reservedConnections` — the remote transactions never take
         * the connections the rest of the system needs (but at least 1: a pool no larger than the reserve keeps none).
         *
         * @param getInt integer read from the configuration: `(key, default) -> value`
         */
        fun fromConfig(prefix: String, getInt: (key: String, defaultValue: Int) -> Int): RemoteTransactionOptions {
            val d = defaults()
            val base = "${prefix}database.remoteTransaction."
            val poolSize = getInt("${prefix}database.pool.maxSize", DEFAULT_POOL_SIZE)
            val reserved = getInt(base + "reservedConnections", DEFAULT_RESERVED_CONNECTIONS)
            return RemoteTransactionOptions(
                idleTimeoutMs = getInt(base + "idleTimeoutSeconds", (d.idleTimeoutMs / 1000).toInt()) * 1000L,
                maxLifetimeMs = getInt(base + "maxLifetimeSeconds", (d.maxLifetimeMs / 1000).toInt()) * 1000L,
                outcomeRetentionMs = getInt(base + "outcomeRetentionSeconds", (d.outcomeRetentionMs / 1000).toInt()) * 1000L,
                maxOpen = getInt(base + "maxOpen", maxOf(1, poolSize - reserved)),
                maxOpenPerOwner = getInt(base + "maxOpenPerOwner", d.maxOpenPerOwner),
                reapIntervalMs = getInt(base + "reapIntervalSeconds", (d.reapIntervalMs / 1000).toInt()) * 1000L,
                maxOpenPerPrincipal = getInt(base + "maxOpenPerUser", d.maxOpenPerPrincipal),
                maxQueuedPerPrincipal = getInt(base + "maxQueuedPerUser", d.maxQueuedPerPrincipal),
                queueWaitMs = getInt(base + "queueWaitSeconds", (d.queueWaitMs / 1000).toInt()) * 1000L,
                maxNestedPerTransaction = getInt(base + "maxNestedPerTransaction", d.maxNestedPerTransaction),
                maxRetainedOutcomes = getInt(base + "maxRetainedOutcomes", d.maxRetainedOutcomes),
            )
        }
    }
}
