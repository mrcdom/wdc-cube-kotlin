package br.com.wdc.framework.persistence.transaction

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.domain.exception.AccessDeniedException
import br.com.wdc.framework.domain.exception.TransactionConflictException
import br.com.wdc.framework.domain.exception.TransactionLimitExceededException
import br.com.wdc.framework.domain.transaction.AfterCommitTasks
import br.com.wdc.framework.domain.transaction.RemoteTransactionNotFoundException
import br.com.wdc.framework.domain.transaction.TransactionSystemException
import br.com.wdc.framework.domain.exception.InvalidRequestException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import javax.sql.DataSource
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.runBlocking

/**
 * Remote transaction coordinator (server side), built on [TransactionScope].
 *
 * Each `txId` — **chosen by the client** — holds a **suspended** [TransactionScope] (live physical transaction, no
 * thread owner). On each request that carries the `txId`, [resume] rebinds the scope to the current thread and
 * [suspend] unbinds it at the end, keeping it alive for the next one. [commit]/[rollback] finish and remove.
 *
 * **One at a time per user.** Each open transaction holds a pooled connection, so the key that answers for the limit
 * (`quotaKey`: the user) has few transactions of its own at once (`maxOpenPerPrincipal`, 1): its other begins wait
 * their turn, in the order they came, a few at a time and for a short while, and past that are refused (429, with the
 * seconds to wait). A transaction opened **beside** an open one (`parentTxId`, a `requiresNew`) waits for no turn —
 * it would wait for the one its own outer transaction holds — and is one at a time per transaction.
 *
 * Transactions idle past the timeout, or alive past the maximum lifetime, are rolled back and removed, avoiding
 * connection leaks (and row locks held) from clients that abandon the transaction. The sweep ([reapExpired]) runs on
 * every [begin] and, once the host calls [startReaper], periodically: without it, a quiet server would keep an
 * abandoned transaction until the next `begin`.
 *
 * **Threads.** [resume] and [suspend] act on the calling thread: the host must run `resume` → work →
 * `suspend` on the same thread (which is what happens when the handler runs with `runBlocking` on the request thread).
 *
 * `afterCommit` tasks scheduled inside a remote transaction run on its [commit], after the connection is
 * returned, on the thread that requested the commit; if rolled back (or reaped as abandoned), they are discarded.
 *
 * @param dataSource the module's DataSource, resolved on each opening
 * @param clock      clock in milliseconds (injectable for tests)
 */
class RemoteTransactionCoordinatorImpl(
    private val dataSource: () -> DataSource?,
    private val options: RemoteTransactionOptions = RemoteTransactionOptions.defaults(),
    private val clock: () -> Long = System::currentTimeMillis,
) : RemoteTransactionCoordinator {

    private val registry = ConcurrentHashMap<String, Entry>()

    /** Index owner → number of open transactions (null owners are left out). */
    private val openByOwner = ConcurrentHashMap<String, Int>()

    /** Index cap key → number of open transactions (the per-owner cap is counted here). */
    private val openByQuota = ConcurrentHashMap<String, Int>()

    /** Rolled back while a request was using them: they close when it unbinds them ([suspend]). */
    private val closingInUse = ConcurrentHashMap<String, Entry>()

    /** Outcome of finished transactions, retained for `outcomeRetentionMs` for idempotency. */
    private val outcomes = ConcurrentHashMap<String, Finalized>()

    /** How many of the [outcomes] are rollbacks of ids never begun here. */
    private val neverBegun = AtomicLong()

    private val begunCount = AtomicLong()
    private val committedCount = AtomicLong()
    private val rolledBackCount = AtomicLong()
    private val reapedCount = AtomicLong()
    private val rejectedByLimitCount = AtomicLong()

    /** The turns of each quota key: its transactions of their own open, and the begins waiting for one. */
    private val turnsByQuota = ConcurrentHashMap<String, Turns>()

    override fun begin(txId: String, ownerKey: String?, quotaKey: String?, parentTxId: String?): String {
        if (txId.isEmpty() || txId.length > RemoteTransactionCoordinator.MAX_TX_ID_LENGTH || !TX_ID.matches(txId)) {
            throw InvalidRequestException(
                "A transaction id is 1 to ${RemoteTransactionCoordinator.MAX_TX_ID_LENGTH} letters, digits or '-'"
            )
        }
        reapExpired() // reclaims expired transactions before checking the caps
        if (alreadyBegun(txId, ownerKey)) return txId
        enforceLimits(quotaKey)
        // beside an open transaction (requiresNew): no turn to wait for, one at a time; otherwise the quota key's turn
        val parent = parentTxId?.let { claimNested(it, ownerKey) }
        val turnKey = if (parent == null) quotaKey else null
        if (turnKey != null) {
            val turnTaken = awaitTurn(
                quotaKey = turnKey,
                txId = txId,
                ownerKey = ownerKey,
            )
            // the same begin, sent again while the first waited: the first opened it meanwhile, and answers for both
            if (!turnTaken) return txId
            // the wait may have been long: the caps again, now that the turn is this begin's
            try {
                enforceLimits(quotaKey)
            } catch (e: TransactionLimitExceededException) {
                giveBack(turnKey, null)
                throw e
            }
        }
        val scope = try {
            val ds = dataSource() ?: throw TransactionSystemException("DataSource not initialized for the remote coordinator")
            TransactionScope.open(ds) // owner, with no thread owner: born suspended
        } catch (e: Exception) {
            giveBack(turnKey, parent)
            throw e as? TransactionSystemException ?: TransactionSystemException("Failed to open remote transaction", e)
        }
        val entry = Entry(scope, ownerKey, quotaKey, turnKey, parent, clock())
        // counted before anyone can find it: whoever finishes it, however soon, takes away a count that is there
        trackOwner(ownerKey, quotaKey)
        if (outcomes.containsKey(txId) || registry.putIfAbsent(txId, entry) != null) {
            // the same id began (or finished) meanwhile, from another request: this one's transaction is not needed
            retire(entry)
            rollbackQuietly(entry)
            if (alreadyBegun(txId, ownerKey)) return txId
            throw TransactionConflictException("Remote transaction id already finished: $txId")
        }
        if (outcomes.containsKey(txId)) {
            // rolled back by its id between the check and the registration: the client gave this begin up. The
            // rollback may have found the transaction and be ending it itself: only one of the two does
            val endsHere = synchronized(entry) {
                if (entry.finished) {
                    false
                } else {
                    entry.finished = true
                    entry.rollingBack = true
                    true
                }
            }
            if (endsHere) {
                retire(entry)
                rollbackQuietly(entry)
                outcomes.putIfAbsent(txId, Finalized(false, ownerKey, clock())) // the id stays finished, whatever else
                registry.remove(txId, entry)
            }
            throw TransactionConflictException("Remote transaction id already finished: $txId")
        }
        if (turnKey != null) announceBegun(turnKey)
        begunCount.incrementAndGet()
        LOG.debug("remote tx opened: {} (owner={}, open={})", txId, ownerKey, registry.size)
        return txId
    }

    /**
     * Whether the id is the owner's transaction already open — the same begin again (its answer was lost). An id
     * another owner holds, or one already finished, is refused.
     */
    private fun alreadyBegun(txId: String, ownerKey: String?): Boolean {
        val open = registry[txId]
        if (open != null) {
            if (open.owner != ownerKey) throw TransactionConflictException("Remote transaction id in use: $txId")
            return true
        }
        if (outcomes.containsKey(txId)) throw TransactionConflictException("Remote transaction id already finished: $txId")
        return false
    }

    /** Takes the place beside the open transaction [parentTxId]: its owner's, and free. */
    private fun claimNested(parentTxId: String, ownerKey: String?): Entry {
        val parent = registry[parentTxId] ?: throw unknown(parentTxId)
        verifyOwner(parent.owner, ownerKey)
        synchronized(parent) {
            if (parent.finished) throw unknown(parentTxId)
            if (parent.nested >= options.maxNestedPerTransaction) {
                throw TransactionConflictException(
                    "Remote transaction $parentTxId already has ${options.maxNestedPerTransaction} beside it open"
                )
            }
            parent.nested++
        }
        return parent
    }

    /**
     * Waits for the turn of [quotaKey]: one of its few transactions of their own. The begins wait in the order they
     * came, up to `maxQueuedPerPrincipal` at once and `queueWaitMs` each — past either, a 429 to try again. A user
     * opening transactions from as many clients as it likes still holds only its few connections.
     *
     * The same begin sent again (its answer was slow, or lost) may be waiting behind the first, for the turn the first
     * is about to take — or took: once the first has opened [txId], this one stops waiting, without a turn.
     *
     * @return `true` with the turn taken; `false` if [txId] is the owner's transaction already open
     */
    private fun awaitTurn(quotaKey: String, txId: String, ownerKey: String?): Boolean {
        while (true) {
            val turns = turnsByQuota.computeIfAbsent(quotaKey) { Turns() }
            turns.lock.lock()
            try {
                if (turnsByQuota[quotaKey] !== turns) continue // let go of while this begin reached it: take the current one
                if (turns.open < options.maxOpenPerPrincipal && turns.waiting == 0) {
                    turns.open++
                    return true
                }
                if (turns.waiting >= options.maxQueuedPerPrincipal) throw refusedTurn(quotaKey, "too many begins waiting")
                turns.waiting++
                var taken = false
                try {
                    var left = TimeUnit.MILLISECONDS.toNanos(options.queueWaitMs)
                    while (turns.open >= options.maxOpenPerPrincipal) {
                        if (alreadyBegun(txId, ownerKey)) return false
                        if (left <= 0) throw refusedTurn(quotaKey, "no turn within ${options.queueWaitMs} ms")
                        left = turns.freed.awaitNanos(left)
                    }
                    turns.open++
                    taken = true
                    return true
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw refusedTurn(quotaKey, "interrupted while waiting")
                } finally {
                    turns.waiting--
                    if (!taken) {
                        // it may have been woken for a turn it leaves without: the next one waiting takes it
                        turns.freed.signal()
                        if (turns.open == 0 && turns.waiting == 0) turnsByQuota.remove(quotaKey, turns)
                    }
                }
            } finally {
                turns.lock.unlock()
            }
        }
    }

    /** A transaction of [quotaKey] is open now: the begins waiting look whether it is theirs, sent before. */
    private fun announceBegun(quotaKey: String) {
        val turns = turnsByQuota[quotaKey] ?: return
        turns.lock.lock()
        try {
            if (turns.waiting > 0) turns.freed.signalAll() // back to waiting in the order they were, if not theirs
        } finally {
            turns.lock.unlock()
        }
    }

    private fun refusedTurn(quotaKey: String, why: String): TransactionLimitExceededException {
        rejectedByLimitCount.incrementAndGet()
        LOG.debug("remote tx begin refused for {}: {}", quotaKey, why)
        return TransactionLimitExceededException(
            "Too many remote transactions at once: $why",
            retryAfterSeconds = maxOf(1L, TimeUnit.MILLISECONDS.toSeconds(options.queueWaitMs)),
        )
    }

    /** The quota key's turn, or the place beside the parent, back: the transaction that took it is over. */
    private fun giveBack(turnKey: String?, parent: Entry?) {
        if (parent != null) {
            synchronized(parent) {
                // it waited for the one beside it, which counts as use: idle only from now on
                parent.lastUsedAt = clock()
                parent.nested--
            }
            return
        }
        val turns = turnKey?.let { turnsByQuota[it] } ?: return
        turns.lock.lock()
        try {
            turns.open--
            turns.freed.signal() // the first begin waiting
            if (turns.open == 0 && turns.waiting == 0) turnsByQuota.remove(turnKey, turns)
        } finally {
            turns.lock.unlock()
        }
    }

    /**
     * A transaction leaves: its owner has one fewer, and its turn (or its place) goes back — once, whoever asks and
     * however many times.
     */
    private fun retire(entry: Entry) {
        if (!entry.retired.compareAndSet(false, true)) return
        untrackOwner(entry)
        giveBack(entry.turnKey, entry.parent)
    }

    override fun resume(txId: String, ownerKey: String?) {
        val entry = registry[txId] ?: throw unknown(txId)
        verifyOwner(entry.owner, ownerKey)
        synchronized(entry) {
            if (entry.finished) throw unknown(txId)
            if (!entry.inUse.compareAndSet(false, true)) {
                throw TransactionConflictException("Remote transaction in use by another request: $txId")
            }
        }
        try {
            TransactionScope.resume(entry.scope)
            entry.lastUsedAt = clock()
        } catch (e: RuntimeException) {
            entry.inUse.set(false)
            throw e
        }
    }

    override fun suspend(txId: String) {
        val entry = registry[txId] ?: closingInUse[txId]
        try {
            // always: even without an entry, the thread must not keep the scope bound
            TransactionScope.suspend()
        } finally {
            if (entry != null) {
                entry.lastUsedAt = clock()
                val closeNow = synchronized(entry) {
                    entry.inUse.set(false)
                    entry.finished && closingInUse.remove(txId, entry)
                }
                // rolled back while this request was using it: close now, already unbound from the thread
                if (closeNow) rollbackQuietly(entry)
            }
        }
    }

    override fun commit(txId: String, ownerKey: String?) = finish(txId, ownerKey, rollback = false)

    override fun rollback(txId: String, ownerKey: String?) = finish(txId, ownerKey, rollback = true)

    override fun status(txId: String, ownerKey: String?): String {
        // The outcome first: a transaction stays registered a while after it is recorded (its afterCommit tasks run
        // meanwhile), and by then it is not open. And again last: it may have been recorded, and the transaction
        // removed, between the two looks — never "unknown" for one that was there.
        return outcomeOf(txId, ownerKey)
            ?: registry[txId]?.let { entry ->
                verifyOwner(entry.owner, ownerKey)
                "open"
            }
            ?: outcomeOf(txId, ownerKey)
            ?: "unknown"
    }

    private fun outcomeOf(txId: String, ownerKey: String?): String? = outcomes[txId]?.let { prior ->
        verifyOwner(prior.owner, ownerKey)
        if (prior.committed) "committed" else "rolledback"
    }

    override fun exists(txId: String?): Boolean = txId != null && registry.containsKey(txId)

    override fun hasOpenTransactionForOwner(ownerKey: String?): Boolean =
        ownerKey != null && openByOwner.containsKey(ownerKey)

    override fun stats(): RemoteTransactionStats = RemoteTransactionStats(
        openNow = registry.size,
        ownersWithOpen = openByOwner.size,
        retainedOutcomes = outcomes.size,
        begun = begunCount.get(),
        committed = committedCount.get(),
        rolledBack = rolledBackCount.get(),
        reaped = reapedCount.get(),
        rejectedByLimit = rejectedByLimitCount.get(),
    )

    // -------------------------------------------------------------------------

    /**
     * Rejects the opening if a cap is reached. **Soft** limit: under high concurrency it may be slightly
     * exceeded (non-atomic check), which is acceptable — the goal is to protect the pool, not to count exactly.
     */
    private fun enforceLimits(ownerKey: String?) {
        if (registry.size >= options.maxOpen) {
            rejectedByLimitCount.incrementAndGet()
            LOG.warn("GLOBAL remote transaction cap reached ({}) — opening rejected", options.maxOpen)
            throw TransactionLimitExceededException(
                "Global limit of open remote transactions reached (${options.maxOpen})"
            )
        }
        if (ownerKey != null && (openByQuota[ownerKey] ?: 0) >= options.maxOpenPerOwner) {
            rejectedByLimitCount.incrementAndGet()
            LOG.warn("PER-OWNER remote transaction cap reached ({}) — owner={}", options.maxOpenPerOwner, ownerKey)
            throw TransactionLimitExceededException(
                "Per-owner limit of open remote transactions reached (${options.maxOpenPerOwner})"
            )
        }
    }

    private fun trackOwner(owner: String?, quota: String?) {
        if (owner != null) openByOwner.merge(owner, 1, Int::plus)
        if (quota != null) openByQuota.merge(quota, 1, Int::plus)
    }

    private fun untrackOwner(entry: Entry) {
        entry.owner?.let { owner -> openByOwner.computeIfPresent(owner) { _, count -> if (count <= 1) null else count - 1 } }
        entry.quota?.let { quota -> openByQuota.computeIfPresent(quota) { _, count -> if (count <= 1) null else count - 1 } }
    }

    private fun finish(txId: String, ownerKey: String?, rollback: Boolean) {
        val entry = registry[txId]
        if (entry != null) {
            verifyOwner(entry.owner, ownerKey)
            val action = synchronized(entry) {
                when {
                    // being rolled back by another request (or by its own begin, given up): the outcome this
                    // rollback asks for, recorded or about to be
                    entry.finished && rollback && entry.rollingBack -> return
                    entry.finished -> Finish.ALREADY
                    entry.inUse.get() -> {
                        // A request is using the transaction now (the client gave up on it by timeout, for example).
                        // Closing the connection under the running statement would make it fail in some arbitrary
                        // way: the commit is refused, and the rollback counts as the outcome now, but closes when
                        // the request unbinds.
                        if (!rollback) {
                            throw TransactionConflictException("Remote transaction in use by a request: $txId; try again")
                        }
                        entry.finished = true
                        entry.rollingBack = true
                        closingInUse[txId] = entry
                        Finish.DEFERRED
                    }
                    else -> {
                        // finished, but still in the registry until its outcome is recorded: meanwhile the status says
                        // open, never unknown — the answer a client that lost the commit's response decides by
                        entry.finished = true
                        entry.rollingBack = rollback
                        Finish.NOW
                    }
                }
            }
            when (action) {
                Finish.NOW -> {
                    retire(entry)
                    try {
                        closeAndRecord(txId, entry, rollback)
                    } finally {
                        registry.remove(txId, entry)
                    }
                    return
                }
                Finish.DEFERRED -> {
                    retire(entry)
                    outcomes[txId] = Finalized(false, entry.owner, clock())
                    registry.remove(txId, entry)
                    rolledBackCount.incrementAndGet()
                    LOG.debug("remote tx rolled back while in use; closes when the request unbinds: {}", txId)
                    return
                }
                Finish.ALREADY -> if (!outcomes.containsKey(txId)) {
                    // another request is finishing it right now: its outcome is not known yet
                    throw TransactionConflictException("Remote transaction being finished: $txId; try again")
                }
            }
        }
        finishAlreadyFinalized(txId, ownerKey, rollback)
    }

    /** Closes the scope (commit/rollback) and records the outcome for idempotency. */
    private fun closeAndRecord(txId: String, entry: Entry, rollback: Boolean) {
        // Commit requested, but a request failed inside the transaction (or someone marked rollback): roll back
        // and say so, instead of answering success to whoever thinks they committed.
        val condemned = !rollback && entry.scope.isRollbackOnly()
        if (condemned) {
            closeAndRecord(txId, entry, rollback = true)
            throw TransactionConflictException(
                "Transaction $txId rolled back: a request inside it failed (or it was marked for rollback)"
            )
        }
        try {
            if (rollback) {
                entry.scope.setRollbackOnly()
            }
            // closes without rebinding to the thread: in JDBC the commit has no thread affinity (with JTA, rebind first)
            entry.scope.close() // owner: commit (or rollback if marked) and close the connection
        } catch (e: Throwable) {
            // Not committed, as far as can be told: the scope rolled back, or dropped the connection. Recorded, so
            // that the status does not say "unknown" of a transaction that was here, and its id does not open another.
            // (A commit the database carried out and whose answer was lost on the way is the one case nobody here can
            // tell from a commit that failed.)
            outcomes[txId] = Finalized(false, entry.owner, clock())
            rolledBackCount.incrementAndGet()
            if (e is Error) throw e
            throw TransactionSystemException("Failed to finish remote transaction $txId", e)
        }
        outcomes[txId] = Finalized(!rollback, entry.owner, clock())
        (if (rollback) rolledBackCount else committedCount).incrementAndGet()
        LOG.debug("remote tx finished ({}): {} (open={})", if (rollback) "rollback" else "commit", txId, registry.size)
        runAfterCommit(entry.scope)
    }

    /**
     * The `afterCommit` tasks scheduled inside the remote transaction, if it committed. They run here, with the
     * connection already returned and no transaction bound to the thread: a task that needs one opens its own.
     */
    private fun runAfterCommit(scope: TransactionScope) {
        val tasks = scope.takeAfterCommit()
        if (tasks.isEmpty()) return
        val bound = TransactionScope.suspend()
        try {
            runBlocking {
                try {
                    AfterCommitTasks.runAll(tasks)
                } catch (_: CancellationException) {
                    // a task's own (a timeout inside it): the commit is done, and its answer is a success
                }
            }
        } finally {
            TransactionScope.resume(bound)
        }
    }

    /** Repetition: the transaction is no longer open. Idempotent if the previous outcome matches the request. */
    private fun finishAlreadyFinalized(txId: String, ownerKey: String?, rollback: Boolean) {
        var prior = outcomes[txId]
        if (prior == null && rollback && ownerKey != null && neverBegun.get() < options.maxRetainedOutcomes) {
            // A rollback of an id never begun here: the client rolls back a begin whose answer it lost, and the begin
            // never arrived — or has not yet. The id is recorded as rolled back, so a begin arriving late is refused
            // instead of opening a transaction nobody will finish.
            prior = outcomes.putIfAbsent(txId, Finalized(false, ownerKey, clock(), neverBegun = true))
            if (prior == null) {
                neverBegun.incrementAndGet()
                // the begin registered meanwhile: it sees this outcome and gives up, or is already there to roll back
                if (registry.containsKey(txId)) {
                    // it is a transaction after all: rolled back as one, with its outcome recorded as such
                    if (outcomes.remove(txId) != null) neverBegun.decrementAndGet()
                    finish(txId, ownerKey, rollback = true)
                }
                return
            }
        }
        if (prior == null) throw unknown(txId)
        verifyOwner(prior.owner, ownerKey)
        if (prior.committed == rollback) {
            throw TransactionConflictException(
                "Transaction $txId already finished as ${if (prior.committed) "committed" else "rolledback"}; " +
                    "the opposite outcome is not accepted"
            )
        }
        // same outcome already applied → successful no-op (previous response lost)
    }

    /**
     * Sweeps expired transactions every [intervalMs] on [executor], until the returned handle is closed. The host
     * calls it once at startup, with an executor it already has, and closes the handle at shutdown. A failing sweep
     * goes to the log and the next one still runs.
     */
    fun startReaper(executor: ScheduledExecutorService, intervalMs: Long = options.reapIntervalMs): AutoCloseable {
        require(intervalMs > 0) { "reap interval must be positive: $intervalMs" }
        val task = executor.scheduleWithFixedDelay({
            try {
                reapExpired()
            } catch (e: Exception) {
                LOG.warn("remote transaction sweep failed", e)
            }
        }, intervalMs, intervalMs, TimeUnit.MILLISECONDS)
        return AutoCloseable { task.cancel(false) }
    }

    /**
     * Rolls back and removes the transactions idle past `idleTimeoutMs` or alive past `maxLifetimeMs`; one in use by
     * a request is left alone. Runs on every [begin] and periodically through [startReaper].
     */
    fun reapExpired() {
        val now = clock()
        if (registry.isNotEmpty()) {
            val idleDeadline = now - options.idleTimeoutMs
            for ((txId, entry) in registry) {
                // while one runs beside it, it waits for that one: not idle, however long that takes (within its
                // lifetime). Asked before the time of its last use, which the one beside it sets on leaving
                val idleExpired = !entry.hasNested() && entry.lastUsedAt < idleDeadline
                val lifetimeExpired = (now - entry.createdAt) >= options.maxLifetimeMs
                val reap = (lifetimeExpired || idleExpired) && synchronized(entry) {
                    if (entry.finished || entry.inUse.get()) {
                        false
                    } else {
                        entry.finished = true
                        entry.rollingBack = true
                        true
                    }
                }
                if (reap) {
                    retire(entry)
                    rollbackQuietly(entry)
                    outcomes[txId] = Finalized(false, entry.owner, now) // reaped = rolledback (disambiguates the repetition)
                    registry.remove(txId, entry) // only now: until the outcome exists, the status says open
                    reapedCount.incrementAndGet()
                    LOG.info(
                        "abandoned remote tx rolled back ({}): {} owner={}",
                        if (lifetimeExpired) "lifetime" else "idle", txId, entry.owner,
                    )
                }
            }
        }
        if (outcomes.isNotEmpty()) {
            val outcomeDeadline = now - options.outcomeRetentionMs
            outcomes.entries.removeIf { (_, outcome) ->
                (outcome.at < outcomeDeadline).also { gone -> if (gone && outcome.neverBegun) neverBegun.decrementAndGet() }
            }
        }
    }

    private fun rollbackQuietly(entry: Entry) {
        try {
            entry.scope.setRollbackOnly()
            entry.scope.close()
        } catch (_: Exception) {
            // best effort — abandoned transaction
        }
    }

    private fun unknown(txId: String) = RemoteTransactionNotFoundException("Unknown or expired remote transaction: $txId")

    /** If the transaction has an owner (non-null key at begin), requires the operation to present the same key. */
    private fun verifyOwner(owner: String?, requesterKey: String?) {
        if (owner != null && owner != requesterKey) {
            throw AccessDeniedException("Remote transaction does not belong to the caller")
        }
    }

    private class Entry(
        val scope: TransactionScope,
        /** Opaque owner key. `null` = transaction without owner (security disabled). */
        val owner: String?,
        /** Per-owner cap key (the owner's, unless [begin] was given a `quotaKey`). */
        val quota: String?,
        /** The quota key whose turn this transaction holds; `null` beside a parent, or not limited. */
        val turnKey: String?,
        /** The open transaction this one runs beside (`requiresNew`); `null` for one of its own. */
        val parent: Entry?,
        val createdAt: Long,
    ) {
        /** Transactions beside this one open now; touch only under the entry's lock. */
        var nested = 0

        fun hasNested(): Boolean = synchronized(this) { nested > 0 }

        val inUse = AtomicBoolean(false)

        /** Its count and its turn (or place) were already given back. */
        val retired = AtomicBoolean(false)

        /** Finished (or with deferred rollback): accepts no more requests. Touch only under the entry's lock. */
        var finished = false

        /**
         * Finished by a rollback, whose outcome may not be recorded yet: a rollback asked meanwhile is the same outcome,
         * and succeeds. Touch only under the entry's lock.
         */
        var rollingBack = false

        @Volatile
        var lastUsedAt: Long = createdAt
    }

    /** The turns of one quota key; guarded by [lock], whose waiters are woken in the order they came. */
    private class Turns {
        val lock = ReentrantLock(true)
        val freed = lock.newCondition()!!
        var open = 0
        var waiting = 0
    }

    private enum class Finish { NOW, DEFERRED, ALREADY }

    /** Retained outcome of a finished transaction. */
    private class Finalized(
        val committed: Boolean,
        val owner: String?,
        val at: Long,
        /** Recorded by a rollback of an id never begun here; these are the ones bounded (`maxRetainedOutcomes`). */
        val neverBegun: Boolean = false,
    )

    private companion object {
        val LOG = Log.getLogger("RemoteTransactionCoordinatorImpl")
        val TX_ID = Regex("[A-Za-z0-9-]+")
    }
}
