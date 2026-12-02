package br.com.wdc.store.persistence.client

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.domain.transaction.AfterCommitTasks
import br.com.wdc.framework.domain.transaction.TransactionContext
import br.com.wdc.framework.domain.transaction.TransactionNotAllowedException
import br.com.wdc.framework.domain.transaction.TransactionRequiredException
import br.com.wdc.framework.domain.transaction.TransactionService
import br.com.wdc.framework.domain.transaction.TransactionSystemException
import br.com.wdc.framework.domain.exception.TransactionConflictException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * The client's [TransactionService]: demarcates, over REST, a transaction that lives on the server.
 *
 * `required` opens the remote transaction under an id made here (`POST /api/tx/begin` with `{"txId"}`); while the block runs, the transport
 * sends the `txId` in `X-Tx-Id` and writes join the same physical transaction on the server; at the end, `commit`
 * (normal return, unless `setRollbackOnly`) or `rollback` (exception). This is what makes several REST writes atomic.
 *
 * **A participant that fails dooms the transaction**, even if its caller catches the exception and carries on: the
 * owner rolls back and throws [TransactionSystemException] instead of returning the block's result. Only an explicit
 * `setRollbackOnly` rolls back without throwing. Same as the local transaction (`TransactionServiceImpl`).
 *
 * **The current transaction goes with the coroutine** that opened it, in its context (and in the coroutines it
 * starts), not with the instance or a thread: HTTP suspends, and an action that runs while the block waits on the
 * network does not inherit the `txId`. The calls of one transaction are still meant to be serial: two calls of the
 * same block at the same time (in coroutines of their own) would both carry the `txId`, and the server refuses
 * concurrent use of it (409).
 *
 * Reads made inside the block run in the transaction too (the transport sends the `txId` on them): they see what it
 * already wrote, and are not blocked by the rows it locked.
 *
 * `notSupported` inside a remote transaction is for **reading** outside it, not for writing: the server cannot
 * tell "suspended transaction" from "lost header" and refuses (409) a write without `X-Tx-Id` from someone who
 * has an open transaction. To write outside it, use `requiresNew`.
 *
 * [afterCommit] stores the task in the current remote transaction and runs it after the remote commit returns
 * successfully, with no current transaction; without a remote transaction, it runs right away.
 *
 * **Cancellation.** A block cancelled halfway still sends its rollback, and a commit already sent is still settled
 * (asked about, if its answer did not come) — the server would otherwise hold the transaction, and the user's turn,
 * until it gave it up as abandoned. The tasks of a transaction that did commit run even so.
 */
class RestTransactionService(private val transport: HttpTransport) : TransactionService {

    /** The current coroutine's transaction, opened by this service. */
    private suspend fun current(): TxState? = transport.currentRemoteTransaction()?.tx as? TxState

    /**
     * The transaction of this coroutine still open on the server, current or set aside (`notSupported`): one opened
     * now is beside it.
     */
    private suspend fun openOnTheServer(): String? =
        transport.currentRemoteTransaction()?.let { it.txId ?: it.suspendedTxId }

    /**
     * Runs [block] outside any remote transaction of the transport: its calls carry no `txId`. The one set aside is
     * remembered, for a transaction opened inside [block] to name.
     */
    private suspend fun <T> outside(block: suspend () -> T): T {
        val suspended = RemoteTransactionElement(
            transport = transport,
            txId = null,
            tx = null,
            suspendedTxId = openOnTheServer(),
        )
        return withContext(suspended) { block() }
    }

    override suspend fun <T> required(work: suspend (TransactionContext) -> T): T {
        val existing = current()
        // none current, but there may be one set aside (`notSupported`): the new one is beside it too
        return if (existing != null) participate(existing, work) else runInNewTx(work, parentTxId = openOnTheServer())
    }

    override suspend fun <T> requiresNew(work: suspend (TransactionContext) -> T): T {
        // beside the outer one, named to the server: it does not wait for the user's turn, which the outer one holds
        val outer = openOnTheServer()
        // suspends the outer one: the block's calls do not carry its txId
        return outside { runInNewTx(work, parentTxId = outer) }
    }

    override suspend fun <T> mandatory(work: suspend (TransactionContext) -> T): T {
        val state = current() ?: throw TransactionRequiredException("mandatory: no active remote transaction")
        return participate(state, work)
    }

    override suspend fun <T> supports(work: suspend (TransactionContext) -> T): T {
        val state = current() ?: return work(NoTx)
        return participate(state, work)
    }

    override suspend fun <T> notSupported(work: suspend (TransactionContext) -> T): T =
        outside { work(NoTx) }

    override suspend fun <T> never(work: suspend (TransactionContext) -> T): T {
        if (current() != null) {
            throw TransactionNotAllowedException("never: a remote transaction is active")
        }
        return work(NoTx)
    }

    override suspend fun afterCommit(task: suspend () -> Unit) {
        val state = current()
        if (state != null) state.afterCommit.add(task) else AfterCommitTasks.runAll(listOf(task))
    }

    /**
     * Runs [work] as a participant of the current remote transaction. A failure dooms the transaction, even if
     * the caller catches it and goes on: that is what the local transaction does (`TransactionServiceImpl`), and
     * without it the commit would confirm on the server what the participant wrote before failing.
     */
    private suspend fun <T> participate(state: TxState, work: suspend (TransactionContext) -> T): T {
        try {
            return work(state)
        } catch (e: Throwable) {
            state.failed = true
            throw e
        }
    }

    private suspend fun <T> runInNewTx(work: suspend (TransactionContext) -> T, parentTxId: String?): T {
        val state = TxState(remoteBegin(parentTxId))
        val inside = RemoteTransactionElement(transport, state.txId, state)
        var entered = false
        val result: T = try {
            withContext(inside) {
                entered = true
                val value = try {
                    work(state)
                } catch (e: Throwable) {
                    // the block's failure is the one that matters; if it is the coroutine being cancelled, the
                    // rollback is sent all the same
                    withContext(NonCancellable) { rollbackQuietly() }
                    throw e
                }
                // still inside the transaction: its txId goes in the commit/rollback header
                if (state.isRollbackOnly()) transport.postJson("/api/tx/rollback", "{}") else commit(state)
                value
            }
        } catch (e: Throwable) {
            // cancelled between the begin and the block: it never ran, and nothing else would roll back
            if (!entered) withContext(NonCancellable + inside) { rollbackQuietly() }
            // committed, and cancelled only then: the tasks waiting for the commit run
            if (state.committed) runAfterCommit(state)
            throw e
        }
        if (state.failed) {
            // a participant failed and the block carried on: it was rolled back, so the result is not a success
            throw TransactionSystemException(PARTICIPANT_FAILED)
        }
        // the remote commit returned successfully, and there is no current transaction anymore: a task that needs one opens its own
        if (state.committed) runAfterCommit(state)
        return result
    }

    /** Runs the tasks of a transaction that committed, out of its context; not cancelled halfway. */
    private suspend fun runAfterCommit(state: TxState) {
        withContext(NonCancellable) {
            try {
                AfterCommitTasks.runAll(state.afterCommit.drain())
            } catch (_: CancellationException) {
                // a task's own (a timeout inside it), since nothing cancels this context: not the caller's concern
            }
        }
    }

    /**
     * Requests the commit. A refusal by the server is final, except a conflict (409): it says the transaction is in
     * use or being finished by another request — the same commit, sent twice on the way, may be the one finishing
     * it — and not what became of it. Nor does a transport failure, or a proxy's answer in the server's place (502,
     * 503, 504) — the commit may have arrived and the response been lost. In those cases the client asks for the
     * outcome (`GET /api/tx/status`) before deciding ([settledAsCommitted]). Committed: success. Still open: roll
     * back and fail. Rolled back, unknown or no answer: fail.
     */
    private suspend fun commit(state: TxState) {
        try {
            transport.postJson("/api/tx/commit", "{}")
        } catch (e: Throwable) {
            if (e.isServerAnswer() && e !is TransactionConflictException) {
                rollbackQuietly() // refused: a rollback of the same txId is accepted or harmless
                throw e
            }
            // no answer, a proxy's in its place (502, 504) or a conflict: the commit may have been carried out. Settled
            // to the end even if the coroutine is cancelled meanwhile (or that is why there was no answer)
            if (!withContext(NonCancellable) { settledAsCommitted() }) throw e
        }
        state.committed = true
    }

    /**
     * What became of a commit that got no answer: `true` if the server committed. A transaction still open is rolled
     * back; one the server is finishing right now (it says open, and refuses the rollback) is asked about again, a few
     * times — its outcome is about to be recorded.
     */
    private suspend fun settledAsCommitted(): Boolean {
        repeat(STATUS_ATTEMPTS) {
            when (remoteStatus()) {
                "committed" -> return true
                "open" -> try {
                    transport.postJson("/api/tx/rollback", "{}")
                    return false // rolled back
                } catch (refused: Throwable) {
                    // 409: being finished, or already committed — the status tells which; anything else: give up
                    if (refused !is TransactionConflictException) return false
                    delay(STATUS_WAIT_MS)
                }
                else -> return false
            }
        }
        return false
    }

    /** The outcome of the current transaction on the server, or `null` if not even that could be learned. */
    private suspend fun remoteStatus(): String? = try {
        // getBytes is authenticated and carries X-Tx-Id in every transport
        val text = transport.getBytes("/api/tx/status")?.decodeToString() ?: return null
        val input = JsonInputFactory.createStringInput(text).input
        var status: String? = null
        input.beginObject()
        while (input.hasNext()) {
            if (input.nextName() == "status") status = input.nextString() else input.skipValue()
        }
        input.endObject()
        status
    } catch (_: Exception) {
        null
    }

    private suspend fun rollbackQuietly() {
        try {
            transport.postJson("/api/tx/rollback", "{}")
        } catch (_: Exception) {
            // best effort: refused (already finished) or no network; the server rolls back the abandoned transaction
        }
    }

    /**
     * Opens the transaction under an id made here, so that a begin whose answer is lost leaves no transaction this
     * client cannot name: it is rolled back by that id, and the block fails. The server records the rollback of an
     * id it never saw, and refuses the begin if it arrives late.
     *
     * @param parentTxId the open transaction this one is opened beside (`requiresNew`)
     */
    private suspend fun remoteBegin(parentTxId: String?): String {
        val chosen = newId()
        val body = if (parentTxId == null) """{"txId":"$chosen"}""" else """{"txId":"$chosen","parentTxId":"$parentTxId"}"""
        val response = try {
            outside { transport.postJson("/api/tx/begin", body) }
        } catch (e: Throwable) {
            // no answer, or one that does not tell (a proxy's 502): it may have been opened. Rolling back an id the
            // server refused, or never saw, is harmless — and is sent also when the failure is this coroutine being cancelled
            withContext(NonCancellable + RemoteTransactionElement(transport, chosen, null)) { rollbackQuietly() }
            throw e
        }
        val input = JsonInputFactory.createStringInput(response).input
        var txId: String? = null
        input.beginObject()
        while (input.hasNext()) {
            if (input.nextName() == "txId") txId = input.nextString() else input.skipValue()
        }
        input.endObject()
        if (txId != chosen) {
            throw TransactionSystemException("begin answered another transaction id: $txId")
        }
        return chosen
    }

    private companion object {
        const val PARTICIPANT_FAILED = "The transaction was rolled back: a call inside it failed."
        const val STATUS_ATTEMPTS = 10
        const val STATUS_WAIT_MS = 200L
    }

    /** An active remote transaction. */
    private class TxState(val txId: String) : TransactionContext {
        /** Rollback requested: rolled back without throwing. */
        var rollbackOnly = false

        /** Doomed by a participant that failed: rolled back, and the owner throws. */
        var failed = false

        /** The server committed it: its tasks for after the commit are due. */
        var committed = false
        val afterCommit = AfterCommitTasks()

        override fun setRollbackOnly() {
            rollbackOnly = true
        }

        override fun isRollbackOnly(): Boolean = rollbackOnly || failed

        override fun isActive(): Boolean = true
    }

    /** The context handed over when there is no transaction (`supports`, `notSupported`, `never`). */
    private object NoTx : TransactionContext {
        override fun setRollbackOnly(): Unit =
            throw IllegalStateException("setRollbackOnly: no active remote transaction in this scope")

        override fun isRollbackOnly(): Boolean = false

        override fun isActive(): Boolean = false
    }
}
