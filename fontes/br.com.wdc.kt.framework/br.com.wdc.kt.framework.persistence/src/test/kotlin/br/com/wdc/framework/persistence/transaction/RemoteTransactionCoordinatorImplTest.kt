package br.com.wdc.framework.persistence.transaction

import br.com.wdc.framework.domain.transaction.RemoteTransactionNotFoundException

import br.com.wdc.framework.domain.exception.AccessDeniedException
import br.com.wdc.framework.domain.exception.TransactionConflictException
import br.com.wdc.framework.domain.exception.TransactionLimitExceededException
import br.com.wdc.framework.domain.transaction.TransactionSystemException
import br.com.wdc.framework.domain.exception.InvalidRequestException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class RemoteTransactionCoordinatorImplTest {

    private lateinit var db: TestDatabase
    private val now = AtomicLong(1_000_000L)

    @BeforeTest
    fun setUp() {
        db = TestDatabase("tx-remote-${System.nanoTime()}")
    }

    @AfterTest
    fun tearDown() {
        assertNull(TransactionScope.current(), "transaction leaked to the thread")
        assertEquals(0, db.openConnections.get(), "connection not returned")
        db.close()
    }

    private fun coordinator(options: RemoteTransactionOptions = RemoteTransactionOptions.defaults()) =
        RemoteTransactionCoordinatorImpl({ db.dataSource }, options) { now.get() }

    /** A "request": rebinds the transaction, works and unbinds — on the same thread, as the REST host does. */
    private fun RemoteTransactionCoordinator.request(txId: String, owner: String?, work: () -> Unit) {
        resume(txId, owner)
        try {
            work()
        } finally {
            suspend(txId)
        }
    }

    /** Runs on another thread and returns the result (or rethrows the failure). */
    private fun <T> onAnotherThread(work: () -> T): T {
        val executor = Executors.newSingleThreadExecutor()
        try {
            return try {
                executor.submit<T> { work() }.get()
            } catch (e: java.util.concurrent.ExecutionException) {
                throw e.cause!!
            }
        } finally {
            executor.shutdown()
        }
    }

    // :: Basic cycle

    @Test
    fun commitAcrossThreads_persistsAllWrites() {
        val coordinator = coordinator()
        val txId = onAnotherThread { coordinator.open("user:1") }
        assertTrue(coordinator.exists(txId))
        assertEquals("open", coordinator.status(txId, "user:1"))

        onAnotherThread { coordinator.request(txId, "user:1") { db.insertInCurrentTx(1) } }
        onAnotherThread { coordinator.request(txId, "user:1") { db.insertInCurrentTx(2) } }
        // nothing visible before the commit
        assertEquals(emptyList(), db.ids())

        onAnotherThread { coordinator.commit(txId, "user:1") }
        assertEquals(listOf(1, 2), db.ids())
        assertFalse(coordinator.exists(txId))
        assertEquals(1, db.acquired.get())
    }

    @Test
    fun rollbackAcrossThreads_discardsAllWrites() {
        val coordinator = coordinator()
        val txId = coordinator.open("user:1")
        onAnotherThread { coordinator.request(txId, "user:1") { db.insertInCurrentTx(1) } }
        onAnotherThread { coordinator.rollback(txId, "user:1") }
        assertEquals(emptyList(), db.ids())
        assertEquals("rolledback", coordinator.status(txId, "user:1"))
    }

    @Test
    fun begin_doesNotAttachTheTransactionToTheCallingThread() {
        val coordinator = coordinator()
        val txId = coordinator.open(null)
        assertNull(TransactionScope.current())
        coordinator.rollback(txId, null)
    }

    @Test
    fun transactionService_insideARequest_joinsTheRemoteTransaction() {
        val coordinator = coordinator()
        val service = TransactionServiceImpl { db.dataSource }
        val txId = coordinator.open("user:1")

        coordinator.request(txId, "user:1") {
            runBlocking { service.required { db.insertInCurrentTx(1) } }
        }
        // required participated: it did not commit on its own
        assertEquals(emptyList(), db.ids())
        assertEquals(1, db.acquired.get())

        coordinator.commit(txId, "user:1")
        assertEquals(listOf(1), db.ids())
    }

    @Test
    fun failureInsideARequest_marksTheRemoteTransaction_soCommitRollsBack() {
        val coordinator = coordinator()
        val service = TransactionServiceImpl { db.dataSource }
        val txId = coordinator.open(null)

        coordinator.request(txId, null) {
            assertFailsWith<IllegalStateException> {
                runBlocking { service.required { db.insertInCurrentTx(1); throw IllegalStateException("boom") } }
            }
        }
        // the commit rolls back and says so: whoever asked for the commit must not think it went through
        assertFailsWith<TransactionConflictException> { coordinator.commit(txId, null) }
        assertEquals(emptyList(), db.ids())
        assertEquals("rolledback", coordinator.status(txId, null))
        coordinator.rollback(txId, null) // the client, seeing the failure, sends rollback: idempotent
    }

    // :: Owner

    @Test
    fun ownerMismatch_isRejected_inEveryOperation() {
        val coordinator = coordinator()
        val txId = coordinator.open("user:1")

        assertFailsWith<AccessDeniedException> { coordinator.resume(txId, "user:2") }
        assertFailsWith<AccessDeniedException> { coordinator.resume(txId, null) }
        assertFailsWith<AccessDeniedException> { coordinator.status(txId, "user:2") }
        assertFailsWith<AccessDeniedException> { coordinator.commit(txId, "user:2") }
        assertFailsWith<AccessDeniedException> { coordinator.rollback(txId, "anon:x") }
        // the refusal neither finishes nor locks the transaction
        assertEquals("open", coordinator.status(txId, "user:1"))

        coordinator.rollback(txId, "user:1")
        // the retained outcome is also protected by the owner
        assertFailsWith<AccessDeniedException> { coordinator.status(txId, "user:2") }
    }

    @Test
    fun ownerlessTransaction_acceptsAnyRequester() {
        val coordinator = coordinator()
        val txId = coordinator.open(null)
        coordinator.request(txId, "user:9") { db.insertInCurrentTx(1) }
        coordinator.commit(txId, null)
        assertEquals(listOf(1), db.ids())
    }

    @Test
    fun hasOpenTransactionForOwner_tracksOpenTransactions() {
        val coordinator = coordinator(RemoteTransactionOptions(maxOpenPerPrincipal = 8))
        assertFalse(coordinator.hasOpenTransactionForOwner("user:1"))
        assertFalse(coordinator.hasOpenTransactionForOwner(null))

        val a = coordinator.open("user:1")
        val b = coordinator.open("user:1")
        assertTrue(coordinator.hasOpenTransactionForOwner("user:1"))
        assertFalse(coordinator.hasOpenTransactionForOwner("user:2"))

        coordinator.commit(a, "user:1")
        assertTrue(coordinator.hasOpenTransactionForOwner("user:1"))
        coordinator.rollback(b, "user:1")
        assertFalse(coordinator.hasOpenTransactionForOwner("user:1"))
    }

    // :: Concurrency

    @Test
    fun concurrentUseOfTheSameTxId_isRejected() {
        val coordinator = coordinator()
        val txId = coordinator.open(null)

        coordinator.resume(txId, null)
        try {
            assertFailsWith<TransactionConflictException> { onAnotherThread { coordinator.resume(txId, null) } }
        } finally {
            coordinator.suspend(txId)
        }
        // once unbound, it can be used again
        onAnotherThread { coordinator.request(txId, null) { db.insertInCurrentTx(1) } }
        coordinator.commit(txId, null)
        assertEquals(listOf(1), db.ids())
    }

    @Test
    fun unknownTxId_isRefused() {
        val coordinator = coordinator()
        assertFailsWith<RemoteTransactionNotFoundException> { coordinator.resume("nope", null) }
        assertFailsWith<RemoteTransactionNotFoundException> { coordinator.commit("nope", null) }
        assertFailsWith<RemoteTransactionNotFoundException> { coordinator.rollback("nope", null) }
        coordinator.suspend("nope") // no-op
        assertFalse(coordinator.exists("nope"))
        assertFalse(coordinator.exists(null))
    }

    @Test
    fun rollbackWhileARequestUsesTheTransaction_waitsForTheRequestToRelease() {
        val coordinator = coordinator()
        val txId = coordinator.open("user:1")

        // the running request (on this thread) holds the transaction; the client gives up and sends rollback
        coordinator.resume(txId, "user:1")
        try {
            db.insertInCurrentTx(1)
            onAnotherThread { coordinator.rollback(txId, "user:1") }
            assertEquals("rolledback", coordinator.status(txId, "user:1"), "the outcome already holds")
            assertFailsWith<RemoteTransactionNotFoundException> { onAnotherThread { coordinator.resume(txId, "user:1") } }
            // the connection was not closed under the request: it keeps working
            db.insertInCurrentTx(2)
            assertEquals(1, db.openConnections.get())
        } finally {
            coordinator.suspend(txId)
        }
        // on unbinding, the transaction closes rolled back
        assertEquals(emptyList(), db.ids())
        assertEquals(0, db.openConnections.get())
        coordinator.rollback(txId, "user:1") // repetition: idempotent
    }

    @Test
    fun commitWhileARequestUsesTheTransaction_isAConflict() {
        val coordinator = coordinator()
        val txId = coordinator.open(null)
        coordinator.resume(txId, null)
        try {
            db.insertInCurrentTx(1)
            assertFailsWith<TransactionConflictException> { onAnotherThread { coordinator.commit(txId, null) } }
        } finally {
            coordinator.suspend(txId)
        }
        coordinator.commit(txId, null) // once released, the commit goes through
        assertEquals(listOf(1), db.ids())
    }

    // :: Caps

    @Test
    fun quotaKey_countsTheCap_whileTheOwnerKeyGuardsTheTransaction() {
        val coordinator = coordinator(RemoteTransactionOptions(maxOpenPerOwner = 2, maxOpenPerPrincipal = 8))
        val a = coordinator.open("user:1/client:a", "user:1")
        val b = coordinator.open("user:1/client:b", "user:1")
        // the cap is the user's: a third client of theirs cannot open
        assertFailsWith<TransactionLimitExceededException> { coordinator.open("user:1/client:c", "user:1") }
        // the refusal of a write without txId is per owner (client instance)
        assertTrue(coordinator.hasOpenTransactionForOwner("user:1/client:a"))
        assertFalse(coordinator.hasOpenTransactionForOwner("user:1/client:c"))
        // another client of the same user cannot use the first one's transaction
        assertFailsWith<AccessDeniedException> { coordinator.resume(a, "user:1/client:b") }
        coordinator.rollback(a, "user:1/client:a")
        coordinator.open("user:1/client:c", "user:1").also { coordinator.rollback(it, "user:1/client:c") }
        coordinator.rollback(b, "user:1/client:b")
    }

    @Test
    fun exceedingMaxOpen_isRejected() {
        val coordinator = coordinator(RemoteTransactionOptions(maxOpen = 2))
        val a = coordinator.open("user:1")
        val b = coordinator.open("user:2")
        assertFailsWith<TransactionLimitExceededException> { coordinator.open("user:3") }
        assertEquals(2, db.acquired.get())

        coordinator.rollback(a, "user:1")
        val c = coordinator.open("user:3") // a slot was freed
        coordinator.rollback(b, "user:2")
        coordinator.rollback(c, "user:3")
    }

    @Test
    fun exceedingMaxOpenPerOwner_isRejected_onlyForThatOwner() {
        val coordinator = coordinator(RemoteTransactionOptions(maxOpenPerOwner = 1))
        val a = coordinator.open("user:1")
        assertFailsWith<TransactionLimitExceededException> { coordinator.open("user:1") }
        val b = coordinator.open("user:2")
        // null owners do not count toward the per-owner cap
        val c = coordinator.open(null)
        val d = coordinator.open(null)
        coordinator.rollback(a, "user:1")
        coordinator.rollback(b, "user:2")
        coordinator.rollback(c, null)
        coordinator.rollback(d, null)
    }

    // :: Reaper

    @Test
    fun idleTransaction_isReapedOnTheNextBegin() {
        val coordinator = coordinator(RemoteTransactionOptions(idleTimeoutMs = 1_000))
        val abandoned = coordinator.open("user:1")
        coordinator.request(abandoned, "user:1") { db.insertInCurrentTx(1) }

        now.addAndGet(1_001)
        val fresh = coordinator.open("user:2")

        assertFalse(coordinator.exists(abandoned))
        assertEquals("rolledback", coordinator.status(abandoned, "user:1"))
        assertFalse(coordinator.hasOpenTransactionForOwner("user:1"))
        assertEquals(emptyList(), db.ids())
        assertEquals(1, coordinator.stats().reaped)
        coordinator.rollback(fresh, "user:2")
    }

    @Test
    fun reapExpired_reclaimsAnAbandonedTransaction_withoutANewBegin() {
        val coordinator = coordinator(RemoteTransactionOptions(idleTimeoutMs = 1_000))
        val abandoned = coordinator.open("user:1")
        coordinator.request(abandoned, "user:1") { db.insertInCurrentTx(1) }

        now.addAndGet(1_001)
        coordinator.reapExpired()

        assertFalse(coordinator.exists(abandoned))
        assertEquals("rolledback", coordinator.status(abandoned, "user:1"))
        assertEquals(0, db.openConnections.get(), "the abandoned transaction's connection is returned")
        assertEquals(1, coordinator.stats().reaped)
    }

    @Test
    fun startReaper_sweepsPeriodically_untilClosed() {
        val coordinator = coordinator(RemoteTransactionOptions(idleTimeoutMs = 1_000))
        val executor = Executors.newSingleThreadScheduledExecutor()
        try {
            val reaper = coordinator.startReaper(executor, intervalMs = 10)
            val abandoned = coordinator.open("user:1")
            now.addAndGet(1_001)
            val deadline = System.currentTimeMillis() + 5_000
            while (coordinator.exists(abandoned) && System.currentTimeMillis() < deadline) Thread.sleep(10)
            assertFalse(coordinator.exists(abandoned), "the reaper rolled back the abandoned transaction")

            reaper.close()
            val afterClose = coordinator.open("user:2")
            now.addAndGet(1_001)
            Thread.sleep(100)
            assertTrue(coordinator.exists(afterClose), "a closed reaper sweeps no more")
            coordinator.rollback(afterClose, "user:2")
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun usingTheTransaction_postponesTheIdleTimeout() {
        val coordinator = coordinator(RemoteTransactionOptions(idleTimeoutMs = 1_000))
        val txId = coordinator.open(null)
        now.addAndGet(900)
        coordinator.request(txId, null) { }
        now.addAndGet(900)
        val other = coordinator.open(null)
        assertTrue(coordinator.exists(txId))
        coordinator.rollback(txId, null)
        coordinator.rollback(other, null)
    }

    @Test
    fun absoluteLifetime_reapsLongLivedTransaction_evenIfKeptBusy() {
        val coordinator = coordinator(RemoteTransactionOptions(idleTimeoutMs = 1_000, maxLifetimeMs = 2_500))
        val txId = coordinator.open(null)
        repeat(3) {
            now.addAndGet(900)
            coordinator.request(txId, null) { }
        }
        // never idle past the timeout, but past its lifetime
        val other = coordinator.open(null)
        assertFalse(coordinator.exists(txId))
        assertEquals("rolledback", coordinator.status(txId, null))
        coordinator.rollback(other, null)
    }

    @Test
    fun transactionInUse_isNotReaped() {
        val coordinator = coordinator(RemoteTransactionOptions(idleTimeoutMs = 1_000))
        val txId = coordinator.open(null)
        coordinator.resume(txId, null)
        try {
            now.addAndGet(5_000)
            val other = onAnotherThread { coordinator.open(null) }
            assertTrue(coordinator.exists(txId))
            onAnotherThread { coordinator.rollback(other, null) }
        } finally {
            coordinator.suspend(txId)
        }
        coordinator.rollback(txId, null)
    }

    // :: Idempotency

    @Test
    fun commitIsIdempotent_andStatusReflectsOutcome() {
        val coordinator = coordinator()
        val txId = coordinator.open("user:1")
        coordinator.request(txId, "user:1") { db.insertInCurrentTx(1) }

        coordinator.commit(txId, "user:1")
        coordinator.commit(txId, "user:1") // previous response lost: repeating is a no-op
        assertEquals("committed", coordinator.status(txId, "user:1"))
        assertEquals(listOf(1), db.ids())
        assertEquals(1, coordinator.stats().committed)
    }

    @Test
    fun rollbackIsIdempotent() {
        val coordinator = coordinator()
        val txId = coordinator.open(null)
        coordinator.rollback(txId, null)
        coordinator.rollback(txId, null)
        assertEquals("rolledback", coordinator.status(txId, null))
        assertEquals(1, coordinator.stats().rolledBack)
    }

    @Test
    fun oppositeOutcome_conflicts() {
        val coordinator = coordinator()
        val committed = coordinator.open(null)
        coordinator.commit(committed, null)
        assertFailsWith<TransactionConflictException> { coordinator.rollback(committed, null) }

        val rolledBack = coordinator.open(null)
        coordinator.rollback(rolledBack, null)
        assertFailsWith<TransactionConflictException> { coordinator.commit(rolledBack, null) }
    }

    @Test
    fun reapedTransaction_countsAsRolledBack_forRetries() {
        val coordinator = coordinator(RemoteTransactionOptions(idleTimeoutMs = 1_000))
        val txId = coordinator.open(null)
        now.addAndGet(2_000)
        val other = coordinator.open(null)

        coordinator.rollback(txId, null) // same outcome: no-op
        assertFailsWith<TransactionConflictException> { coordinator.commit(txId, null) }
        coordinator.rollback(other, null)
    }

    @Test
    fun outcome_isForgottenAfterTheRetentionWindow() {
        val coordinator = coordinator(RemoteTransactionOptions(outcomeRetentionMs = 1_000))
        val txId = coordinator.open(null)
        coordinator.commit(txId, null)
        assertEquals("committed", coordinator.status(txId, null))

        now.addAndGet(1_001)
        val other = coordinator.open(null) // the sweep happens on begin
        assertEquals("unknown", coordinator.status(txId, null))
        assertFailsWith<RemoteTransactionNotFoundException> { coordinator.commit(txId, null) }
        coordinator.rollback(other, null)
    }

    @Test
    fun statusUnknown_forUnseenTxId() {
        assertEquals("unknown", coordinator().status("never-seen", "user:1"))
    }

    // :: Metrics and configuration

    @Test
    fun stats_reflectGaugesAndCounters() {
        val coordinator = coordinator(RemoteTransactionOptions(maxOpen = 3, maxOpenPerPrincipal = 8))
        val a = coordinator.open("user:1")
        val b = coordinator.open("user:1")
        val c = coordinator.open("user:2")
        assertFailsWith<TransactionLimitExceededException> { coordinator.open("user:3") }

        assertEquals(
            RemoteTransactionStats(
                openNow = 3, ownersWithOpen = 2, retainedOutcomes = 0,
                begun = 3, committed = 0, rolledBack = 0, reaped = 0, rejectedByLimit = 1,
            ),
            coordinator.stats(),
        )

        coordinator.commit(a, "user:1")
        coordinator.rollback(b, "user:1")
        coordinator.rollback(c, "user:2")

        assertEquals(
            RemoteTransactionStats(
                openNow = 0, ownersWithOpen = 0, retainedOutcomes = 3,
                begun = 3, committed = 1, rolledBack = 2, reaped = 0, rejectedByLimit = 1,
            ),
            coordinator.stats(),
        )
    }

    @Test
    fun withoutDataSource_beginFailsClearly() {
        val unconfigured = RemoteTransactionCoordinatorImpl({ null })
        assertFailsWith<TransactionSystemException> { unconfigured.open(null) }
    }

    @Test
    fun options_fromConfig_readsSecondsAndFallsBackToDefaults() {
        val config = mapOf(
            "x.database.remoteTransaction.idleTimeoutSeconds" to 30,
            "x.database.remoteTransaction.maxOpen" to 7,
            "x.database.remoteTransaction.reapIntervalSeconds" to 5,
        )
        val options = RemoteTransactionOptions.fromConfig("x.") { key, default -> config[key] ?: default }

        assertEquals(30_000L, options.idleTimeoutMs)
        assertEquals(7, options.maxOpen)
        assertEquals(5_000L, options.reapIntervalMs)
        assertEquals(RemoteTransactionOptions.DEFAULT_MAX_LIFETIME_MS, options.maxLifetimeMs)
        assertEquals(RemoteTransactionOptions.DEFAULT_OUTCOME_RETENTION_MS, options.outcomeRetentionMs)
        assertEquals(RemoteTransactionOptions.DEFAULT_MAX_OPEN_PER_OWNER, options.maxOpenPerOwner)
        // without maxOpen: the pool's size less the connections reserved for the rest
        val byPool = RemoteTransactionOptions.fromConfig("") { key, default -> if (key == "database.pool.maxSize") 30 else default }
        assertEquals(30 - RemoteTransactionOptions.DEFAULT_RESERVED_CONNECTIONS, byPool.maxOpen)
        val tinyPool = RemoteTransactionOptions.fromConfig("") { key, default -> if (key == "database.pool.maxSize") 4 else default }
        assertEquals(1, tinyPool.maxOpen)
        val defaults = RemoteTransactionOptions.defaults().copy(
            maxOpen = RemoteTransactionOptions.DEFAULT_POOL_SIZE - RemoteTransactionOptions.DEFAULT_RESERVED_CONNECTIONS,
        )
        assertEquals(defaults, RemoteTransactionOptions.fromConfig("") { _, d -> d })
    }

    // :: The id is the client's

    @Test
    fun theSameBeginAgain_isTheTransactionAlreadyOpen() {
        val coordinator = coordinator()
        assertEquals("tx-1", coordinator.begin("tx-1", "user:1"))
        assertEquals("tx-1", coordinator.begin("tx-1", "user:1"), "the answer of the first was lost: the same one")
        assertEquals(1, db.acquired.get(), "one connection, not two")

        // an id someone else holds, and one already finished, are refused
        assertFailsWith<TransactionConflictException> { coordinator.begin("tx-1", "user:2") }
        coordinator.commit("tx-1", "user:1")
        assertFailsWith<TransactionConflictException> { coordinator.begin("tx-1", "user:1") }
    }

    @Test
    fun anIdThatIsNoToken_isRefused() {
        val coordinator = coordinator()
        for (bad in listOf("", "a b", "a/b", "x".repeat(RemoteTransactionCoordinator.MAX_TX_ID_LENGTH + 1), "é")) {
            assertFailsWith<InvalidRequestException>(bad) { coordinator.begin(bad, "user:1") }
        }
        assertEquals(0, db.acquired.get())
    }

    @Test
    fun aRollbackOfAnIdNeverBegun_isRecorded_andTheBeginArrivingLateIsRefused() {
        val coordinator = coordinator()
        // the client lost the begin's answer and rolls back by the id it chose; the begin has not arrived
        coordinator.rollback("lost-begin", "user:1")
        assertEquals("rolledback", coordinator.status("lost-begin", "user:1"))
        assertFailsWith<TransactionConflictException> { coordinator.begin("lost-begin", "user:1") }
        assertEquals(0, db.acquired.get(), "no transaction nobody will finish")

        // a commit of an unknown id, and a rollback by no one, record nothing
        assertFailsWith<RemoteTransactionNotFoundException> { coordinator.commit("never", "user:1") }
        assertFailsWith<RemoteTransactionNotFoundException> { coordinator.rollback("never", null) }
    }

    @Test
    fun rollbacksOfIdsNeverBegun_areRecordedUpToABound() {
        val coordinator = coordinator(RemoteTransactionOptions(maxRetainedOutcomes = 2))
        coordinator.rollback("a", "user:1")
        coordinator.rollback("b", "user:1")
        assertFailsWith<RemoteTransactionNotFoundException> { coordinator.rollback("c", "user:1") }
        assertEquals(2, coordinator.stats().retainedOutcomes)
    }

    // :: One at a time per user

    @Test
    fun aSecondBegin_waitsItsTurn_andTakesItWhenTheFirstEnds() {
        val coordinator = coordinator()
        val first = coordinator.open("user:1/client:a", "user:1")
        val executor = Executors.newSingleThreadExecutor()
        try {
            // another client of the same user: the turn is the user's
            val second = executor.submit<String> { coordinator.open("user:1/client:b", "user:1") }
            Thread.sleep(150)
            assertFalse(second.isDone, "it waits")
            assertEquals(1, db.acquired.get(), "holding no connection meanwhile")
            // another user does not wait
            coordinator.open("user:2").also { coordinator.rollback(it, "user:2") }

            coordinator.commit(first, "user:1/client:a")
            val txId = second.get(5, TimeUnit.SECONDS)
            coordinator.rollback(txId, "user:1/client:b")
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun aBeginThatWaitedTheWholeTime_orFindsTheQueueFull_isRefusedWithTheSecondsToWait() {
        val coordinator = coordinator(RemoteTransactionOptions(maxQueuedPerPrincipal = 1, queueWaitMs = 400))
        val first = coordinator.open("user:1")
        val executor = Executors.newSingleThreadExecutor()
        try {
            val waiting = executor.submit<String> { coordinator.open("user:1") }
            Thread.sleep(100)
            // the queue has its one: the next is refused at once
            val full = assertFailsWith<TransactionLimitExceededException> { coordinator.open("user:1") }
            assertEquals(1L, full.retryAfterSeconds)
            // and the one waiting, when its time is over
            val timedOut = assertFailsWith<java.util.concurrent.ExecutionException> { waiting.get(5, TimeUnit.SECONDS) }
            assertTrue(timedOut.cause is TransactionLimitExceededException, "${timedOut.cause}")
            assertEquals(2, coordinator.stats().rejectedByLimit)
        } finally {
            executor.shutdownNow()
        }
        coordinator.rollback(first, "user:1")
        // the turn is free again
        coordinator.open("user:1").also { coordinator.rollback(it, "user:1") }
    }

    @Test
    fun aTransactionBesideAnOpenOne_waitsForNoTurn_andIsOneAtATime() {
        val coordinator = coordinator()
        val outer = coordinator.open("user:1")
        // a requiresNew inside it: it would wait for the turn its own outer transaction holds
        val inner = coordinator.begin("inner", "user:1", "user:1", outer)
        assertFailsWith<TransactionConflictException> { coordinator.begin("second-inner", "user:1", "user:1", outer) }
        // the parent is the owner's, and open
        assertFailsWith<AccessDeniedException> { coordinator.begin("theirs", "user:2", "user:2", outer) }
        assertFailsWith<RemoteTransactionNotFoundException> { coordinator.begin("orphan", "user:1", "user:1", "no-such-tx") }

        coordinator.commit(inner, "user:1")
        // the place beside it is free again
        coordinator.begin("inner-2", "user:1", "user:1", outer).also { coordinator.rollback(it, "user:1") }
        coordinator.commit(outer, "user:1")
    }

    @Test
    fun aChainOfTransactionsBesideEachOther_isBoundedByTheUsersTotal() {
        val coordinator = coordinator() // maxOpenPerOwner = 4
        var parent = coordinator.open("user:1")
        val chain = arrayListOf(parent)
        repeat(3) { i -> parent = coordinator.begin("beside-$i", "user:1", "user:1", parent).also(chain::add) }
        // each waits for no turn, but the user's transactions in all are few: no chain takes the pool
        assertFailsWith<TransactionLimitExceededException> { coordinator.begin("one-too-many", "user:1", "user:1", parent) }
        assertEquals(4, db.acquired.get())
        chain.reversed().forEach { coordinator.rollback(it, "user:1") }
    }

    @Test
    fun theBoundOnRollbacksOfIdsNeverBegun_doesNotCountTheOutcomesOfRealTransactions() {
        val coordinator = coordinator(RemoteTransactionOptions(maxRetainedOutcomes = 1))
        repeat(3) { coordinator.open("user:1").also { coordinator.commit(it, "user:1") } }
        coordinator.rollback("lost", "user:1")
        assertEquals("rolledback", coordinator.status("lost", "user:1"))
    }

    @Test
    fun whileOneRunsBesideIt_aTransactionIsNotIdle() {
        val coordinator = coordinator(RemoteTransactionOptions(idleTimeoutMs = 1_000, maxLifetimeMs = 10_000))
        val outer = coordinator.open("user:1")
        val inner = coordinator.begin("inner", "user:1", "user:1", outer)
        now.addAndGet(900)
        coordinator.request(inner, "user:1") { }
        now.addAndGet(900) // the outer one has had no call for 1.8 s, but waits for the inner one
        coordinator.reapExpired()
        assertEquals("open", coordinator.status(outer, "user:1"))

        coordinator.commit(inner, "user:1")
        // the wait is over just now: its caller has the idle time, from here, to come back to it
        coordinator.reapExpired()
        assertEquals("open", coordinator.status(outer, "user:1"))
        now.addAndGet(1_000)
        coordinator.reapExpired()
        assertEquals("open", coordinator.status(outer, "user:1"))
        now.addAndGet(1)
        coordinator.reapExpired()
        assertEquals("rolledback", coordinator.status(outer, "user:1"))
    }

    @Test
    fun theSameBeginSentAgainWhileTheFirstWaitsItsTurn_isAnsweredByTheFirst_notRefused() {
        val coordinator = coordinator(RemoteTransactionOptions(queueWaitMs = 600))
        val ahead = coordinator.open("user:1")
        val executor = Executors.newFixedThreadPool(2)
        try {
            val first = executor.submit<String> {
                coordinator.begin(
                    txId = "resent",
                    ownerKey = "user:1",
                )
            }
            Thread.sleep(100)
            val again = executor.submit<String> {
                coordinator.begin(
                    txId = "resent",
                    ownerKey = "user:1",
                )
            }
            Thread.sleep(100)
            assertFalse(first.isDone || again.isDone, "both wait")

            coordinator.rollback(ahead, "user:1")
            assertEquals("resent", first.get(5, TimeUnit.SECONDS))
            // the turn it waited for is the one its own first sending holds: waiting on would end in a refusal, and
            // the client that got one rolls the id back — the transaction just opened
            assertEquals("resent", again.get(5, TimeUnit.SECONDS))
            assertEquals(2, db.acquired.get(), "one transaction for the two sendings")
            assertEquals(0, coordinator.stats().rejectedByLimit)
        } finally {
            executor.shutdownNow()
        }
        coordinator.commit("resent", "user:1")
        // and the turn is one, given back once
        coordinator.open("user:1").also { coordinator.rollback(it, "user:1") }
    }

    // :: The outcome a client that lost the commit's answer decides by

    @Test
    fun whileItIsBeingFinished_theStatusSaysOpen_neverUnknown() {
        val committing = java.util.concurrent.CountDownLatch(1)
        val letGo = java.util.concurrent.CountDownLatch(1)
        // a database whose commit takes a while
        val slow = object : javax.sql.DataSource by db.dataSource {
            override fun getConnection(): java.sql.Connection {
                val real = db.dataSource.connection
                return java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(java.sql.Connection::class.java)) { _, method, args ->
                    if (method.name == "commit") {
                        committing.countDown()
                        letGo.await(10, TimeUnit.SECONDS)
                    }
                    try {
                        method.invoke(real, *(args ?: emptyArray()))
                    } catch (e: java.lang.reflect.InvocationTargetException) {
                        throw e.cause!!
                    }
                } as java.sql.Connection
            }
        }
        val coordinator = RemoteTransactionCoordinatorImpl({ slow }, RemoteTransactionOptions.defaults()) { now.get() }
        val txId = coordinator.open("user:1")
        coordinator.request(txId, "user:1") { db.insertInCurrentTx(1) }
        val executor = Executors.newSingleThreadExecutor()
        try {
            val commit = executor.submit { coordinator.commit(txId, "user:1") }
            assertTrue(committing.await(5, TimeUnit.SECONDS))
            // the commit's answer was lost, and the client asks: not "unknown", which it would read as a failure
            assertEquals("open", coordinator.status(txId, "user:1"))
            // nor does a second commit learn an outcome that is not there yet
            assertFailsWith<TransactionConflictException> { coordinator.commit(txId, "user:1") }
            letGo.countDown()
            commit.get(5, TimeUnit.SECONDS)
        } finally {
            letGo.countDown()
            executor.shutdownNow()
        }
        assertEquals("committed", coordinator.status(txId, "user:1"))
        coordinator.commit(txId, "user:1") // and now the same commit again is a no-op
        assertEquals(listOf(1), db.ids())
    }

    @Test
    fun whileItsAfterCommitTasksRun_theStatusSaysCommitted_notOpen() {
        val running = java.util.concurrent.CountDownLatch(1)
        val letGo = java.util.concurrent.CountDownLatch(1)
        val service = TransactionServiceImpl { db.dataSource }
        val coordinator = coordinator()
        val txId = coordinator.open("user:1")
        coordinator.request(txId, "user:1") {
            runBlocking {
                service.required {
                    db.insertInCurrentTx(1)
                    service.afterCommit {
                        running.countDown()
                        letGo.await(10, TimeUnit.SECONDS)
                    }
                }
            }
        }
        val executor = Executors.newSingleThreadExecutor()
        try {
            val commit = executor.submit { coordinator.commit(txId, "user:1") }
            assertTrue(running.await(5, TimeUnit.SECONDS))
            // the commit's answer was lost, and the client asks: "open" would have it roll back, and fail, what is done
            assertEquals("committed", coordinator.status(txId, "user:1"))
            coordinator.commit(txId, "user:1") // the same commit again: done already
            assertFailsWith<TransactionConflictException> { coordinator.rollback(txId, "user:1") }
            letGo.countDown()
            commit.get(5, TimeUnit.SECONDS)
        } finally {
            letGo.countDown()
            executor.shutdownNow()
        }
        assertEquals("committed", coordinator.status(txId, "user:1"))
        assertEquals(listOf(1), db.ids())
    }

    @Test
    fun aCommitTheDatabaseRefuses_isRememberedAsRolledBack_andItsIdOpensNoOther() {
        val coordinator = coordinator()
        val txId = coordinator.open("user:1")
        coordinator.request(txId, "user:1") { db.insertInCurrentTx(1) }
        db.failNextCommit = true

        assertFailsWith<TransactionSystemException> { coordinator.commit(txId, "user:1") }

        assertEquals("rolledback", coordinator.status(txId, "user:1"))
        assertEquals(1, coordinator.stats().rolledBack)
        assertFailsWith<TransactionConflictException> {
            coordinator.begin(
                txId = txId,
                ownerKey = "user:1",
            )
        }
        // asked again, the commit is told what became of it; the rollback is done already
        assertFailsWith<TransactionConflictException> { coordinator.commit(txId, "user:1") }
        coordinator.rollback(txId, "user:1")
        assertEquals(emptyList(), db.ids())
    }
}
