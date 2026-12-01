package br.com.wdc.framework.persistence.transaction

import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.SQLException
import javax.sql.DataSource
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TransactionScopeTest {

    private lateinit var db: TestDatabase

    @BeforeTest
    fun setUp() {
        db = TestDatabase("tx-scope-${System.nanoTime()}")
    }

    @AfterTest
    fun tearDown() {
        assertNull(TransactionScope.current(), "transaction leaked to the thread")
        assertEquals(0, db.openConnections.get(), "connection not returned")
        db.close()
    }

    @Test
    fun beginNew_installsAnOwner_andCloseCommits() {
        val scope = TransactionScope.beginNew(db.dataSource)
        assertSame(scope, TransactionScope.current())
        assertTrue(TransactionScope.isActive())
        assertFalse(scope.connection().autoCommit)
        db.insertInCurrentTx(1)
        scope.close()
        assertEquals(listOf(1), db.ids())
    }

    @Test
    fun begin_withActiveTransaction_returnsAParticipant() {
        val owner = TransactionScope.begin(db.dataSource)
        val participant = TransactionScope.begin(db.dataSource)
        assertNotSame(owner, participant)
        assertSame(owner.connection(), participant.connection())
        assertEquals(1, db.acquired.get())

        db.insertInCurrentTx(1)
        participant.close()
        // closing the participant neither commits nor removes the owner from the thread
        assertSame(owner, TransactionScope.current())
        assertEquals(emptyList(), db.ids())

        owner.close()
        assertEquals(listOf(1), db.ids())
    }

    @Test
    fun setRollbackOnly_onParticipant_marksTheOwner() {
        val owner = TransactionScope.begin(db.dataSource)
        val participant = TransactionScope.begin(db.dataSource)
        db.insertInCurrentTx(1)
        participant.setRollbackOnly()
        assertTrue(owner.isRollbackOnly())
        participant.close()
        owner.close()
        assertEquals(emptyList(), db.ids())
    }

    @Test
    fun suspend_keepsTheTransactionAlive_andResumeRestoresIt() {
        val first = TransactionScope.beginNew(db.dataSource)
        db.insertInCurrentTx(1)

        val suspended = TransactionScope.suspend()
        assertSame(first, suspended)
        assertNull(TransactionScope.current())

        val second = TransactionScope.beginNew(db.dataSource)
        assertNotSame(first.connection(), second.connection())
        db.insertInCurrentTx(2)
        second.close()
        assertEquals(listOf(2), db.ids())

        TransactionScope.resume(suspended)
        assertSame(first, TransactionScope.current())
        first.close()
        assertEquals(listOf(1, 2), db.ids())
    }

    @Test
    fun suspend_withoutTransaction_isNull_andResumeNullIsNoOp() {
        assertNull(TransactionScope.suspend())
        TransactionScope.resume(null)
        assertNull(TransactionScope.current())
    }

    @Test
    fun close_isIdempotent_andConnectionIsRefusedAfterwards() {
        val scope = TransactionScope.beginNew(db.dataSource)
        scope.close()
        scope.close()
        assertFailsWith<IllegalStateException> { scope.connection() }
        assertEquals(1, db.acquired.get())
    }

    @Test
    fun close_ofASuspendedScope_doesNotDisturbTheCurrentOne() {
        val first = TransactionScope.beginNew(db.dataSource)
        val suspended = TransactionScope.suspend()!!
        val second = TransactionScope.beginNew(db.dataSource)

        suspended.close()
        assertSame(second, TransactionScope.current())

        second.close()
        assertSame(first, suspended)
    }

    @Test
    fun close_restoresAutoCommit_beforeReturningTheConnection() {
        val scope = TransactionScope.beginNew(db.dataSource)
        val connection = scope.connection()
        scope.setRollbackOnly()
        scope.close()
        assertTrue(connection.isClosed)
    }

    @Test
    fun commitFailure_rollsBack_andReleasesTheConnection() {
        val scope = TransactionScope.beginNew(db.dataSource)
        db.insertInCurrentTx(1)
        db.failNextCommit = true
        assertFailsWith<java.sql.SQLException> { scope.close() }
        assertEquals(emptyList(), db.ids())
    }

    // :: A transaction neither committed nor rolled back

    /** A DataSource whose connections cannot roll back; with [refuseCommit], nor commit. */
    private fun unableToRollBack(calls: MutableList<String>, refuseCommit: Boolean = false): DataSource =
        object : DataSource by db.dataSource {
            override fun getConnection(): Connection {
                val real = db.dataSource.connection
                return Proxy.newProxyInstance(Connection::class.java.classLoader, arrayOf(Connection::class.java)) { _, method, args ->
                    calls.add(if (method.name == "setAutoCommit") "setAutoCommit(${args[0]})" else method.name)
                    if (method.name == "rollback") throw SQLException("rollback refused (test)")
                    if (refuseCommit && method.name == "commit") throw SQLException("commit refused (test)")
                    try {
                        method.invoke(real, *(args ?: emptyArray()))
                    } catch (e: InvocationTargetException) {
                        throw e.targetException
                    }
                } as Connection
            }
        }

    @Test
    fun aRollbackThatCannotBeDone_doesNotBecomeACommit() {
        val calls = ArrayList<String>()
        val scope = TransactionScope.beginNew(unableToRollBack(calls))
        db.insertInCurrentTx(1)
        scope.setRollbackOnly()

        assertFailsWith<SQLException> { scope.close() }

        assertEquals(emptyList(), db.ids(), "the write that was to be rolled back was committed")
        // back in autocommit, the connection would have committed what it still held
        assertFalse("setAutoCommit(true)" in calls, "autocommit restored over an undecided transaction: $calls")
        assertTrue("abort" in calls, "the connection was not discarded: $calls")
    }

    @Test
    fun aCommitThatFails_andCannotBeRolledBack_leavesNothingWritten() {
        val calls = ArrayList<String>()
        val scope = TransactionScope.beginNew(
            unableToRollBack(
                calls = calls,
                refuseCommit = true,
            )
        )
        db.insertInCurrentTx(1)

        val failure = assertFailsWith<SQLException> { scope.close() }

        assertEquals("commit refused (test)", failure.message)
        assertEquals(1, failure.suppressed.size)
        assertEquals(emptyList(), db.ids())
        assertFalse("setAutoCommit(true)" in calls, "autocommit restored over an undecided transaction: $calls")
        assertTrue(scope.takeAfterCommit().isEmpty())
    }

    // :: What the connection is told, in order

    /** A DataSource whose connections note each call they get, and may refuse to leave autocommit. */
    private fun noting(calls: MutableList<String>, refuseTransactions: Boolean): DataSource =
        object : DataSource by db.dataSource {
            override fun getConnection(): Connection {
                val real = db.dataSource.connection
                return Proxy.newProxyInstance(Connection::class.java.classLoader, arrayOf(Connection::class.java)) { _, method, args ->
                    val leavesAutoCommit = method.name == "setAutoCommit" && args[0] == false
                    calls.add(if (method.name == "setAutoCommit") "setAutoCommit(${args[0]})" else method.name)
                    if (refuseTransactions && leavesAutoCommit) throw SQLException("no transactions here (test)")
                    try {
                        method.invoke(real, *(args ?: emptyArray()))
                    } catch (e: InvocationTargetException) {
                        throw e.targetException
                    }
                } as Connection
            }
        }

    @Test
    fun close_givesTheConnectionBackInAutoCommit_asItCame() {
        val calls = ArrayList<String>()
        val dataSource = noting(
            calls = calls,
            refuseTransactions = false,
        )
        val scope = TransactionScope.beginNew(dataSource)
        scope.close()

        // a pool hands the same connection to the next caller, who expects it as a new one
        val restored = calls.indexOf("setAutoCommit(true)")
        assertTrue(restored > calls.indexOf("commit"), "after the commit: $calls")
        assertTrue(restored < calls.indexOf("close"), "before it goes back: $calls")
    }

    @Test
    fun aConnectionThatCannotOpenATransaction_isReturned_andNoScopeIsLeft() {
        val calls = ArrayList<String>()
        val dataSource = noting(
            calls = calls,
            refuseTransactions = true,
        )
        assertFailsWith<SQLException> { TransactionScope.beginNew(dataSource) }
        assertEquals("close", calls.last(), "the connection taken goes back: $calls")
        assertNull(TransactionScope.current())
    }
}
