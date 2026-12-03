package br.com.wdc.framework.persistence.transaction

import br.com.wdc.framework.domain.exception.TransactionConflictException
import br.com.wdc.framework.domain.exception.AccessDeniedException
import br.com.wdc.framework.domain.exception.TransactionLimitExceededException
import br.com.wdc.framework.domain.transaction.RemoteTransactionNotFoundException
import br.com.wdc.framework.domain.transaction.TransactionSystemException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.sql.DataSource
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * The edges of [RemoteTransactionCoordinatorImpl]: the exact instant a transaction expires, what a turn is given back
 * on, how the counts come down, and who may ask for an outcome again.
 */
class RemoteTransactionBoundariesTest {

    private lateinit var db: TestDatabase
    private val now = AtomicLong(1_000_000L)

    @BeforeTest
    fun setUp() {
        db = TestDatabase("tx-remote-edges-${System.nanoTime()}")
    }

    @AfterTest
    fun tearDown() {
        assertNull(TransactionScope.current(), "transaction leaked to the thread")
        assertEquals(0, db.openConnections.get(), "connection not returned")
        db.close()
    }

    private fun coordinator(
        options: RemoteTransactionOptions = RemoteTransactionOptions.defaults(),
        dataSource: () -> DataSource? = { db.dataSource },
    ) = RemoteTransactionCoordinatorImpl(
        dataSource = dataSource,
        options = options,
        clock = { now.get() },
    )

    /** Runs on another thread and returns the result (or rethrows the failure). */
    private fun <T> onAnotherThread(work: () -> T): T {
        val executor = Executors.newSingleThreadExecutor()
        try {
            return try {
                executor.submit<T> { work() }.get()
            } catch (e: ExecutionException) {
                throw e.cause!!
            }
        } finally {
            executor.shutdown()
        }
    }

    // :: The id

    @Test
    fun anIdOfTheLongestLength_isAccepted() {
        val coordinator = coordinator()
        val longest = "x".repeat(RemoteTransactionCoordinator.MAX_TX_ID_LENGTH)
        val begun = coordinator.begin(
            txId = longest,
            ownerKey = "user:1",
        )
        assertEquals(longest, begun)
        assertTrue(coordinator.exists(longest))
        coordinator.rollback(
            txId = longest,
            ownerKey = "user:1",
        )
    }

    // :: The turn, and the place beside a transaction, go back

    @Test
    fun aBeginThatFailsToOpen_givesItsTurnBack() {
        val poolDown = AtomicBoolean(true)
        val coordinator = coordinator(
            options = RemoteTransactionOptions(queueWaitMs = 300),
            dataSource = { if (poolDown.get()) throw IllegalStateException("pool down (test)") else db.dataSource },
        )
        val failure = assertFailsWith<TransactionSystemException> { coordinator.open("user:1") }
        assertTrue(failure.cause is IllegalStateException, "the cause is kept: ${failure.cause}")

        poolDown.set(false)
        // nobody holds the user's turn: the next begin takes it, instead of waiting for one that never comes back
        val txId = coordinator.open("user:1")
        coordinator.rollback(
            txId = txId,
            ownerKey = "user:1",
        )
        assertEquals(0L, coordinator.stats().rejectedByLimit)
    }

    @Test
    fun aBeginBesideAnOpenOneThatFailsToOpen_givesItsPlaceBack() {
        val poolDown = AtomicBoolean(false)
        val coordinator = coordinator(dataSource = { if (poolDown.get()) null else db.dataSource })
        val outer = coordinator.open("user:1")

        poolDown.set(true)
        assertFailsWith<TransactionSystemException> {
            coordinator.begin(
                txId = "inner",
                ownerKey = "user:1",
                quotaKey = "user:1",
                parentTxId = outer,
            )
        }
        poolDown.set(false)
        // the one place beside the outer transaction is free: the failed begin did not keep it
        val inner = coordinator.begin(
            txId = "inner",
            ownerKey = "user:1",
            quotaKey = "user:1",
            parentTxId = outer,
        )
        coordinator.rollback(
            txId = inner,
            ownerKey = "user:1",
        )
        coordinator.rollback(
            txId = outer,
            ownerKey = "user:1",
        )
    }

    @Test
    fun aRollbackWhileARequestUsesTheTransaction_freesTheUsersTurnAtOnce() {
        val coordinator = coordinator(RemoteTransactionOptions(queueWaitMs = 300))
        val txId = coordinator.open("user:1")

        coordinator.resume(
            txId = txId,
            ownerKey = "user:1",
        )
        try {
            onAnotherThread {
                coordinator.rollback(
                    txId = txId,
                    ownerKey = "user:1",
                )
            }
            // the outcome is settled: the user has no transaction open, and may begin the next without waiting
            // for the request that still runs
            assertFalse(coordinator.hasOpenTransactionForOwner("user:1"))
            val next = onAnotherThread { coordinator.open("user:1") }
            onAnotherThread {
                coordinator.rollback(
                    txId = next,
                    ownerKey = "user:1",
                )
            }
        } finally {
            coordinator.suspend(txId)
        }
    }

    // :: The queue of a user's begins

    @Test
    fun aBeginThatGotItsTurnAfterWaiting_holdsIt_andLeavesTheQueue() {
        val coordinator = coordinator(
            RemoteTransactionOptions(
                maxQueuedPerPrincipal = 1,
                queueWaitMs = 5_000,
            )
        )
        val first = coordinator.open("user:1")
        val executor = Executors.newFixedThreadPool(2)
        try {
            val second = executor.submit<String> { coordinator.open("user:1") }
            Thread.sleep(150)
            coordinator.commit(
                txId = first,
                ownerKey = "user:1",
            )
            val secondId = second.get(5, TimeUnit.SECONDS)

            // the turn is the second's now, and the one place in the queue is free again: a third waits there
            val third = executor.submit<String> { coordinator.open("user:1") }
            Thread.sleep(150)
            assertFalse(third.isDone, "the turn is taken, and the queue has room: it waits")
            assertEquals(1, db.openConnections.get(), "holding no connection meanwhile")

            coordinator.rollback(
                txId = secondId,
                ownerKey = "user:1",
            )
            val thirdId = third.get(5, TimeUnit.SECONDS)
            coordinator.rollback(
                txId = thirdId,
                ownerKey = "user:1",
            )
            assertEquals(0L, coordinator.stats().rejectedByLimit)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun aFullQueue_refusesTheNextBeginAtOnce_withoutMakingItWait() {
        val coordinator = coordinator(
            RemoteTransactionOptions(
                maxQueuedPerPrincipal = 1,
                queueWaitMs = 5_000,
            )
        )
        val first = coordinator.open("user:1")
        val executor = Executors.newFixedThreadPool(2)
        try {
            val waiting = executor.submit<String> { coordinator.open("user:1") }
            Thread.sleep(150)

            // far sooner than the 5 s a begin may wait: the refusal does not depend on the wait running out
            val refused = executor.submit<String> { coordinator.open("user:1") }
            val failure = assertFailsWith<ExecutionException> { refused.get(2, TimeUnit.SECONDS) }
            val limit = failure.cause as? TransactionLimitExceededException
                ?: throw AssertionError("refused for another reason: ${failure.cause}")
            assertEquals(5L, limit.retryAfterSeconds, "the seconds to wait are the queue's")
            assertFalse(waiting.isDone, "the one in the queue keeps its place")

            coordinator.commit(
                txId = first,
                ownerKey = "user:1",
            )
            val waitedId = waiting.get(5, TimeUnit.SECONDS)
            coordinator.rollback(
                txId = waitedId,
                ownerKey = "user:1",
            )
        } finally {
            executor.shutdownNow()
        }
    }

    // :: The counts come down as transactions end

    @Test
    fun theUsersCount_comesDownByOne_withEachTransactionThatEnds() {
        val coordinator = coordinator(
            RemoteTransactionOptions(
                maxOpenPerOwner = 2,
                maxOpenPerPrincipal = 8,
            )
        )
        val a = coordinator.open("user:1")
        val b = coordinator.open("user:1")
        coordinator.rollback(
            txId = a,
            ownerKey = "user:1",
        )
        // one of two ended: there is room for one more, not for two
        val c = coordinator.open("user:1")
        assertFailsWith<TransactionLimitExceededException> { coordinator.open("user:1") }

        coordinator.commit(
            txId = b,
            ownerKey = "user:1",
        )
        coordinator.commit(
            txId = c,
            ownerKey = "user:1",
        )
        // all ended: the count starts over
        val d = coordinator.open("user:1")
        val e = coordinator.open("user:1")
        assertFailsWith<TransactionLimitExceededException> { coordinator.open("user:1") }
        coordinator.rollback(
            txId = d,
            ownerKey = "user:1",
        )
        coordinator.rollback(
            txId = e,
            ownerKey = "user:1",
        )
    }

    // :: The exact instant

    @Test
    fun aRollbackWhileAnotherRollsTheTransactionBack_isDone_aCommitThenIsRefused() {
        val coordinator = coordinator()
        val txId = coordinator.open("user:1")
        val inside = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        // the first rollback is held inside the connection's rollback, its outcome not recorded yet
        db.onRollback = {
            db.onRollback = null
            inside.countDown()
            release.await(10, TimeUnit.SECONDS)
        }
        val executor = Executors.newSingleThreadExecutor()
        try {
            val first = executor.submit { coordinator.rollback(txId, "user:1") }
            assertTrue(inside.await(10, TimeUnit.SECONDS), "the first rollback did not reach the connection")

            // the same outcome, asked meanwhile: done
            coordinator.rollback(txId, "user:1")
            // the opposite one is not known to be possible yet: refused, to be asked again
            assertFailsWith<TransactionConflictException> { coordinator.commit(txId, "user:1") }

            release.countDown()
            first.get(10, TimeUnit.SECONDS)
            assertEquals("rolledback", coordinator.status(txId, "user:1"))
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun aBeginAndARollbackOfTheSameIdAtOnce_leaveNoCountNorTurnBehind() {
        val coordinator = coordinator(RemoteTransactionOptions(queueWaitMs = 200))
        val executor = Executors.newFixedThreadPool(2)
        try {
            repeat(5_000) { round ->
                val txId = "raced-$round"
                val start = java.util.concurrent.CyclicBarrier(2)
                val begin = executor.submit {
                    start.await()
                    try {
                        coordinator.begin(
                            txId = txId,
                            ownerKey = "user:1",
                        )
                    } catch (_: br.com.wdc.framework.domain.exception.TransactionConflictException) {
                        // the rollback came first: the begin is refused
                    }
                }
                val rollback = executor.submit {
                    start.await()
                    // as soon as the transaction is there to be found — or at once, every few rounds
                    var spins = if (round % 4 == 0) 0 else 1_000_000
                    while (!coordinator.exists(txId) && spins-- > 0) Thread.onSpinWait()
                    coordinator.rollback(txId, "user:1")
                }
                begin.get(10, TimeUnit.SECONDS)
                rollback.get(10, TimeUnit.SECONDS)
                // whichever came first, the id ends rolled back (again, if the begin came after the rollback's look)
                coordinator.rollback(txId, "user:1")

                assertEquals("rolledback", coordinator.status(txId, "user:1"), "round $round")
                assertFalse(coordinator.hasOpenTransactionForOwner("user:1"), "round $round: the user is counted with one open")
                assertEquals(0, coordinator.stats().openNow, "round $round")
                assertEquals(0, db.openConnections.get(), "round $round")
            }
            // the turn was given back once per transaction, no more and no less: one at a time still
            val held = coordinator.open("user:1")
            assertFailsWith<TransactionLimitExceededException> { coordinator.open("user:1") }
            coordinator.rollback(held, "user:1")
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun aTransaction_isIdleOnlyPastTheTimeout_notAtIt() {
        val coordinator = coordinator(RemoteTransactionOptions(idleTimeoutMs = 1_000))
        val txId = coordinator.open(null)

        now.addAndGet(1_000)
        coordinator.reapExpired()
        assertTrue(coordinator.exists(txId), "idle for exactly the timeout: still open")

        now.addAndGet(1)
        coordinator.reapExpired()
        assertFalse(coordinator.exists(txId))
        assertEquals(1L, coordinator.stats().reaped)
    }

    @Test
    fun aTransaction_endsAtItsLifetime_andNotBefore() {
        val coordinator = coordinator(
            RemoteTransactionOptions(
                idleTimeoutMs = 60_000,
                maxLifetimeMs = 2_000,
            )
        )
        val txId = coordinator.open(null)

        now.addAndGet(1_999)
        coordinator.reapExpired()
        assertTrue(coordinator.exists(txId), "one millisecond short of its lifetime")

        now.addAndGet(1)
        coordinator.reapExpired()
        assertFalse(coordinator.exists(txId))
        val status = coordinator.status(
            txId = txId,
            ownerKey = null,
        )
        assertEquals("rolledback", status)
    }

    @Test
    fun theTimeARequestTakes_countsAsUse_untilItEnds() {
        val coordinator = coordinator(RemoteTransactionOptions(idleTimeoutMs = 1_000))
        val txId = coordinator.open(null)

        coordinator.resume(
            txId = txId,
            ownerKey = null,
        )
        now.addAndGet(900) // a slow request
        coordinator.suspend(txId)

        // 1.8 s after it began, but 0.9 s after the request ended: the idle time counts from the end
        now.addAndGet(900)
        coordinator.reapExpired()
        assertTrue(coordinator.exists(txId))
        coordinator.rollback(
            txId = txId,
            ownerKey = null,
        )
    }

    @Test
    fun anOutcome_isRememberedForTheWholeRetention_andForgottenPastIt() {
        val coordinator = coordinator(RemoteTransactionOptions(outcomeRetentionMs = 1_000))
        val txId = coordinator.open(null)
        coordinator.commit(
            txId = txId,
            ownerKey = null,
        )

        now.addAndGet(1_000)
        coordinator.reapExpired()
        val atTheEnd = coordinator.status(
            txId = txId,
            ownerKey = null,
        )
        assertEquals("committed", atTheEnd)

        now.addAndGet(1)
        coordinator.reapExpired()
        val past = coordinator.status(
            txId = txId,
            ownerKey = null,
        )
        assertEquals("unknown", past)
    }

    // :: Rollbacks of ids never begun

    @Test
    fun theBoundOnRollbacksOfIdsNeverBegun_isFreedByTheirOwnOutcomesExpiring_andByNothingElse() {
        val coordinator = coordinator(
            RemoteTransactionOptions(
                outcomeRetentionMs = 1_000,
                maxRetainedOutcomes = 1,
            )
        )
        // the outcome of a real transaction expires: it never counted toward the bound, and frees nothing of it
        val real = coordinator.open("user:1")
        coordinator.commit(
            txId = real,
            ownerKey = "user:1",
        )
        now.addAndGet(1_001)
        coordinator.reapExpired()

        coordinator.rollback(
            txId = "never-begun-a",
            ownerKey = "user:1",
        )
        // a sweep that finds nothing expired frees nothing either
        coordinator.reapExpired()
        assertFailsWith<RemoteTransactionNotFoundException> {
            coordinator.rollback(
                txId = "never-begun-b",
                ownerKey = "user:1",
            )
        }

        // the recorded one expires: its place is free
        now.addAndGet(1_001)
        coordinator.reapExpired()
        coordinator.rollback(
            txId = "never-begun-c",
            ownerKey = "user:1",
        )
        val recorded = coordinator.status(
            txId = "never-begun-c",
            ownerKey = "user:1",
        )
        assertEquals("rolledback", recorded)
    }

    // :: The outcome belongs to the owner

    @Test
    fun aFinishRepeatedBySomeoneElse_isDenied_whateverTheOutcomeWas() {
        val coordinator = coordinator()
        val committed = coordinator.open("user:1")
        coordinator.commit(
            txId = committed,
            ownerKey = "user:1",
        )
        // neither "already committed" (a no-op) nor "it was committed, not rolled back" (a conflict) is theirs to learn
        assertFailsWith<AccessDeniedException> {
            coordinator.commit(
                txId = committed,
                ownerKey = "user:2",
            )
        }
        assertFailsWith<AccessDeniedException> {
            coordinator.rollback(
                txId = committed,
                ownerKey = "user:2",
            )
        }

        // the same for an id recorded by a rollback that came before its begin
        coordinator.rollback(
            txId = "lost-begin",
            ownerKey = "user:1",
        )
        assertFailsWith<AccessDeniedException> {
            coordinator.rollback(
                txId = "lost-begin",
                ownerKey = "user:2",
            )
        }
    }

    // :: afterCommit on the thread that commits

    @Test
    fun theTasksOfARemoteCommit_runOutsideTheCommittersOwnTransaction_whichIsBoundAgainAfterwards() {
        val coordinator = coordinator()
        val service = TransactionServiceImpl { db.dataSource }
        var ran = false
        var duringTheTask: TransactionScope? = null

        val remote = coordinator.open(null)
        coordinator.resume(
            txId = remote,
            ownerKey = null,
        )
        try {
            runBlocking {
                service.required {
                    service.afterCommit {
                        ran = true
                        duringTheTask = TransactionScope.current()
                    }
                }
            }
        } finally {
            coordinator.suspend(remote)
        }

        // whoever asks for the commit is inside a transaction of its own
        val own = TransactionScope.beginNew(db.dataSource)
        try {
            coordinator.commit(
                txId = remote,
                ownerKey = null,
            )
            assertTrue(ran)
            assertNull(duringTheTask, "the task does not inherit the committer's transaction")
            assertSame(own, TransactionScope.current(), "and the committer has it back")
        } finally {
            own.setRollbackOnly()
            own.close()
        }
    }
}
