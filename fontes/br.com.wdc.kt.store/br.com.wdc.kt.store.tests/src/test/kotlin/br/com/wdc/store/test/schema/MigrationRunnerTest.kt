package br.com.wdc.store.test.schema

import br.com.wdc.framework.migration.Migration
import br.com.wdc.framework.migration.MigrationRunner
import br.com.wdc.store.scripts.sgbd.DBCreate
import br.com.wdc.store.test.util.TestDatabase
import java.sql.Connection
import java.sql.SQLException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** A step that writes a row and then, when told to, fails: what a data conversion interrupted halfway looks like. */
class Migration_Test_WritesThenFails(private val connection: Connection, var fail: Boolean) : Migration {
    override fun steps() = listOf(Migration.step("step01_writeARow") { step01_writeARow() })

    private fun step01_writeARow() {
        connection.createStatement().use { it.executeUpdate("INSERT INTO T_RUNNER_PROBE (NOTE) VALUES ('converted')") }
        if (fail) throw SQLException("interrupted halfway (test)")
    }
}

/** A step that tells when it starts and waits for leave to go on, so a test can hold it while another runner arrives. */
class Migration_Test_Held(private val connection: Connection, private val entered: AtomicInteger, private val goOn: () -> Unit) : Migration {
    override fun steps() = listOf(Migration.step("step01_writeARow") { step01_writeARow() })

    private fun step01_writeARow() {
        entered.incrementAndGet()
        goOn()
        connection.createStatement().use { it.executeUpdate("INSERT INTO T_RUNNER_PROBE (NOTE) VALUES ('once')") }
    }
}

/** How [MigrationRunner] runs a step: whole or not at all, and once however many runners find it pending. */
class MigrationRunnerTest {

    private lateinit var database: TestDatabase

    @BeforeTest
    fun createTheSchema() {
        database = TestDatabase.open("migration-runner-${counter.incrementAndGet()}")
        database.dataSource.connection.use { connection ->
            DBCreate().withConnection(connection).withSkipReset().run()
            connection.createStatement().use { it.execute("CREATE TABLE T_RUNNER_PROBE (NOTE VARCHAR(50))") }
        }
    }

    @AfterTest
    fun closeTheDatabase() = database.close()

    private fun count(sql: String): Int = database.dataSource.connection.use { connection ->
        connection.createStatement().use { stmt -> stmt.executeQuery(sql).use { rs -> rs.next(); rs.getInt(1) } }
    }

    private fun probeRows() = count("SELECT COUNT(*) FROM T_RUNNER_PROBE")

    private fun recorded(script: String) = count("SELECT COUNT(*) FROM EN_MIGRATION_LOG WHERE SCRIPT_NAME = '$script'")

    @Test
    fun aStepThatFailsHalfway_leavesNothingBehind_andRunsWholeTheNextTime() {
        database.dataSource.connection.use { connection ->
            val script = Migration_Test_WritesThenFails(connection, fail = true)
            assertFailsWith<SQLException> { MigrationRunner(connection).run(script) }
            assertEquals(0, probeRows(), "what the step wrote before failing is undone")
            assertEquals(0, recorded("Migration_Test_WritesThenFails"))
            assertEquals(true, connection.autoCommit, "the connection goes back as it came")

            script.fail = false
            MigrationRunner(connection).run(script)
            assertEquals(1, probeRows())
            assertEquals(1, recorded("Migration_Test_WritesThenFails"))

            // recorded: it does not run again
            MigrationRunner(connection).run(script)
            assertEquals(1, probeRows())
        }
    }

    @Test
    fun insideTheCallersTransaction_theStepAndItsRecord_areTheCallersToCommit() {
        database.dataSource.connection.use { connection ->
            connection.autoCommit = false
            MigrationRunner(connection).run(Migration_Test_WritesThenFails(connection, fail = false))
            connection.rollback()
            connection.autoCommit = true
        }
        assertEquals(0, probeRows())
        assertEquals(0, recorded("Migration_Test_WritesThenFails"))
    }

    @Test
    fun twoRunnersThatFindAStepPending_runItOnce() {
        val entered = AtomicInteger()
        val second = AtomicReference<Thread>()
        val failure = AtomicReference<Throwable>()
        val bothStarted = CountDownLatch(1)

        // the first runner inside the step waits until the second either is kept waiting or has got into the step too
        val goOn = {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
            while (System.nanoTime() < deadline) {
                val state = second.get()?.state
                if (entered.get() > 1 || state == Thread.State.WAITING || state == Thread.State.BLOCKED || state == Thread.State.TERMINATED) break
                Thread.sleep(5)
            }
        }
        fun runner(name: String) = thread(start = false, name = name) {
            try {
                bothStarted.await()
                database.dataSource.connection.use { connection ->
                    MigrationRunner(connection).run(Migration_Test_Held(connection, entered, goOn))
                }
            } catch (e: Throwable) {
                failure.compareAndSet(null, e)
            }
        }
        val a = runner("runner-a")
        val b = runner("runner-b")
        a.start()
        bothStarted.countDown()
        // the second arrives while the first is inside the step
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (entered.get() == 0 && System.nanoTime() < deadline) Thread.sleep(5)
        second.set(b)
        b.start()
        a.join(30_000)
        b.join(30_000)

        assertNull(failure.get())
        assertEquals(1, probeRows(), "the step ran once")
        assertEquals(1, recorded("Migration_Test_Held"))
    }

    private companion object {
        val counter = AtomicInteger()
    }
}
