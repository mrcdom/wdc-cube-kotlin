package br.com.wdc.framework.migration

import br.com.wdc.framework.migration.Migration.Companion.step
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MigrationRunnerTest {

    private lateinit var connection: Connection
    private val ran = mutableListOf<String>()

    @BeforeTest
    fun open() {
        connection = DriverManager.getConnection("jdbc:h2:mem:migration_${System.nanoTime()}", "sa", "")
    }

    @AfterTest
    fun close() {
        connection.close()
    }

    private fun execute(sql: String) {
        connection.createStatement().use { it.execute(sql) }
    }

    private fun count(table: String): Int =
        connection.createStatement().use { s -> s.executeQuery("SELECT COUNT(*) FROM $table").use { it.next(); it.getInt(1) } }

    private inner class AddNotes : Migration {
        override fun steps() = listOf(
            step("table") {
                ran += "table"
                execute("CREATE TABLE NOTES (ID BIGINT PRIMARY KEY)")
            },
            step("row") {
                ran += "row"
                execute("INSERT INTO NOTES (ID) VALUES (1)")
            },
        )
    }

    @Test
    fun eachStepRunsOnce_andIsRecordedUnderItsMigration() {
        MigrationLog.DEFAULT.create(connection)
        val runner = MigrationRunner(connection)

        runner.run(listOf(AddNotes()))
        runner.run(AddNotes())

        assertEquals(listOf("table", "row"), ran)
        assertEquals(setOf("table", "row"), runner.executedSteps("AddNotes"))
        assertEquals(2, count("EN_MIGRATION_LOG"))
    }

    @Test
    fun aLogOfItsOwnName_isMadeAndUsed() {
        val log = MigrationLog.named("APP_SCHEMA_LOG", "APP_SCHEMA_LOG_SEQ")
        log.create(connection)
        log.create(connection)

        MigrationRunner(connection, log).run(AddNotes())

        assertEquals(2, count("APP_SCHEMA_LOG"))
        assertEquals("UK_APP_SCHEMA_LOG_STEP", log.uniqueStep)
    }

    @Test
    fun aStepThatFails_leavesNoRecord_andRunsAgainNextTime() {
        MigrationLog.DEFAULT.create(connection)
        execute("CREATE TABLE NOTES (ID BIGINT PRIMARY KEY)")
        val failing = object : Migration {
            override val name = "Failing"
            override fun steps() = listOf(
                step("twice") {
                    execute("INSERT INTO NOTES (ID) VALUES (7)")
                    execute("INSERT INTO NOTES (ID) VALUES (7)")
                },
            )
        }
        val runner = MigrationRunner(connection)

        val failure = assertFailsWith<SQLException> { runner.run(failing) }

        assertTrue("Failing.twice" in failure.message.orEmpty(), failure.message)
        assertEquals(emptySet(), runner.executedSteps("Failing"))
        assertEquals(0, count("NOTES"), "its change went back with it")
    }

    @Test
    fun aNameThatIsNoPlainIdentifier_isRefused() {
        assertFailsWith<IllegalArgumentException> { MigrationLog.named("LOG; DROP TABLE X", "SQ") }
    }
}
