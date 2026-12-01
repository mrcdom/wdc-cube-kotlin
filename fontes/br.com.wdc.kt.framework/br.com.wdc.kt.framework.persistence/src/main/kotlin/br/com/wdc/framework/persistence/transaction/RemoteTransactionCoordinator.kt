package br.com.wdc.framework.persistence.transaction

/**
 * Coordinator of **client-driven transactions over REST** (server side).
 *
 * Lets the client demarcate a transaction that spans **several HTTP requests** against the same backend: the
 * server keeps the physical transaction open between calls, identified by a `txId`, and rebinds it to the
 * thread serving each request.
 *
 * - [begin] — opens a transaction under the `txId` the client chose, and keeps it suspended;
 * - [resume] / [suspend] — bind/unbind the transaction on the current thread (around each request that
 *   carries the `txId`);
 * - [commit] / [rollback] — finish and remove from the registry.
 *
 * **Owner (`ownerKey`):** an **opaque** key given at [begin] and revalidated on every following operation —
 * the coordinator only compares strings, without knowing the concept of user. The calling layer translates
 * identity → key (and decides what to do with `null`).
 *
 * **Server-side persistence** SPI: consumed only by the REST host, hence outside the domain. Each `txId`
 * keeps a connection alive until commit/rollback — hence the cleanup of abandoned transactions.
 */
interface RemoteTransactionCoordinator {

    /**
     * Opens a (suspended) transaction under [txId], an id **the client chose**: a begin whose answer is lost leaves no
     * transaction the client cannot name and roll back. The same begin again (same id, same owner) is the transaction
     * already open; an id another owner holds, or one already finished, is refused
     * (`TransactionConflictException`); one that is not 1 to [MAX_TX_ID_LENGTH] letters, digits or `-`,
     * `InvalidRequestException`.
     *
     * @param ownerKey opaque owner key (revalidated on following operations); `null` = no owner
     * @param quotaKey who answers for the limits — the user, when the owner is finer (user + client instance): it has
     *   few transactions of its own open at once, and its other begins wait their turn or are refused
     *   (`TransactionLimitExceededException`). `null` = not limited
     * @param parentTxId the open transaction this one is opened beside (a `requiresNew` inside it): of the same owner,
     *   it waits for no turn, and is one at a time per transaction
     * @return [txId]
     */
    fun begin(txId: String, ownerKey: String?, quotaKey: String? = ownerKey, parentTxId: String? = null): String

    /** Rebinds the transaction to the current thread. Fails if unknown, already in use, or if [ownerKey] differs. */
    fun resume(txId: String, ownerKey: String?)

    /** Unbinds the transaction from the current thread, keeping it alive for the next request. */
    fun suspend(txId: String)

    /**
     * Finishes with COMMIT and removes from the registry (validates [ownerKey]). **Idempotent**: repeating the
     * commit of an already committed transaction (previous response lost) is a successful no-op, within the
     * outcome retention window. Repeating as rollback something already committed conflicts.
     */
    fun commit(txId: String, ownerKey: String?)

    /** Finishes with ROLLBACK and removes from the registry (validates [ownerKey]). **Idempotent**, symmetric to [commit]. */
    fun rollback(txId: String, ownerKey: String?)

    /**
     * State of the transaction for the caller, disambiguating a lost finish response.
     *
     * @return `"open"` (registered and alive, or being finished: its outcome is not recorded yet),
     *         `"committed"`/`"rolledback"` (finished, within retention) or `"unknown"` (never existed or retention
     *         expired). Validates [ownerKey].
     */
    fun status(txId: String, ownerKey: String?): String

    /** `true` if there is a transaction registered for [txId]. */
    fun exists(txId: String?): Boolean

    /** Metrics snapshot (current gauges + accumulated counters). */
    fun stats(): RemoteTransactionStats

    /**
     * `true` if there is any remote transaction open for this (non-null) [ownerKey]. Lets the host detect a
     * write that arrived **without** the `txId` although the caller has an open remote transaction — a sign
     * of broken header propagation, which would otherwise autocommit outside the transaction.
     */
    fun hasOpenTransactionForOwner(ownerKey: String?): Boolean

    companion object {
        /** The longest transaction id accepted (a UUID has 36 characters). */
        const val MAX_TX_ID_LENGTH = 64
    }
}
