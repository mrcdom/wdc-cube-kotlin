package br.com.wdc.store.scripts.sgbd

import br.com.wdc.framework.commons.log.Log
import java.sql.Connection
import java.sql.SQLException
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import org.jooq.SQLDialect

/**
 * Runs the steps of a migration script the database has not run yet, in order, each one once.
 *
 * **A step and its record are one transaction.** A step that fails halfway leaves nothing behind — neither part of its
 * changes nor its record —, so the next run starts it over from the state it expects; and a step is never left done but
 * unrecorded, to be done again (a conversion of data applied twice converts what was already converted). On H2 this
 * holds for the steps that change data: a statement that changes the schema commits by itself there.
 *
 * **One runner at a time** takes a step: two instances of the application starting together against the same
 * database would both find it not yet run. The second waits for the first and then finds the step recorded. Inside
 * one JVM a lock does it; between processes, on PostgreSQL, a lock on the migration log, held until the step commits.
 *
 * With a connection that is already inside a transaction (not in autocommit), the steps run in it, and the commit is
 * the caller's.
 */
class MigrationRunner(private val connection: Connection) {

    private val postgres = DBCreate.detectDialect(connection) == SQLDialect.POSTGRES

    private val nextIdSql =
        if (postgres) "SELECT nextval('sq_migration_log')"
        else "SELECT NEXT VALUE FOR SQ_MIGRATION_LOG"


    @Throws(SQLException::class)
    fun run(migrationScript: Any): MigrationRunner {
        val scriptName = migrationScript::class.java.simpleName
        val executedSteps = loadExecutedSteps(scriptName)

        val stepMethods = migrationScript::class.java.declaredMethods
            .filter { java.lang.reflect.Modifier.isPublic(it.modifiers) }
            .filter { it.parameterCount == 0 }
            .filter { it.name.lowercase().startsWith(STEP_PREFIX) }
            .sortedBy { extractStepNumber(it) }

        for (method in stepMethods) {
            val stepName = method.name

            if (stepName in executedSteps) {
                LOG.debug("Skipping already executed step: {}.{}", scriptName, stepName)
                continue
            }

            try {
                val ran = STEP_LOCK.withLock {
                    asOneUnit {
                        lockTheLog()
                        // looked at again, now that no one else can be running it
                        if (stepName in loadExecutedSteps(scriptName)) {
                            false
                        } else {
                            LOG.info("Executing migration step: {}.{}", scriptName, stepName)
                            method.invoke(migrationScript)
                            recordStep(scriptName, stepName)
                            true
                        }
                    }
                }
                if (ran) {
                    LOG.info("Completed migration step: {}.{}", scriptName, stepName)
                } else {
                    LOG.debug("Skipping step another runner executed meanwhile: {}.{}", scriptName, stepName)
                }
            } catch (e: Exception) {
                throw SQLException("Migration step failed: $scriptName.$stepName", e)
            }
        }

        return this
    }

    /**
     * Runs [work] as one transaction when the connection is in autocommit: committed if it ends, rolled back if it
     * fails. Inside a transaction, just runs it.
     */
    private fun <R> asOneUnit(work: () -> R): R {
        if (!connection.autoCommit) return work()
        connection.autoCommit = false
        try {
            val result = try {
                work().also { connection.commit() }
            } catch (failed: Throwable) {
                try {
                    connection.rollback()
                } catch (suppressed: SQLException) {
                    failed.addSuppressed(suppressed)
                }
                throw failed
            }
            return result
        } finally {
            connection.autoCommit = true
        }
    }

    /** Keeps the other processes' runners out until this transaction ends (PostgreSQL; readers are not held). */
    private fun lockTheLog() {
        if (!postgres) return
        connection.createStatement().use { it.execute("LOCK TABLE EN_MIGRATION_LOG IN EXCLUSIVE MODE") }
    }

    private fun loadExecutedSteps(scriptName: String): Set<String> {
        val steps = mutableSetOf<String>()
        connection.prepareStatement("SELECT STEP_NAME FROM EN_MIGRATION_LOG WHERE SCRIPT_NAME = ?").use { ps ->
            ps.setString(1, scriptName)
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    rs.getString(1)?.let { steps.add(it) }
                }
            }
        }
        return steps
    }

    private fun recordStep(scriptName: String, stepName: String) {
        val nextId = connection.createStatement().use { stmt ->
            stmt.executeQuery(nextIdSql).use { rs ->
                if (!rs.next()) throw SQLException("No value returned from sequence")
                rs.getLong(1)
            }
        }
        connection.prepareStatement(
            "INSERT INTO EN_MIGRATION_LOG (ID, SCRIPT_NAME, STEP_NAME, EXECUTED_AT) VALUES (?, ?, ?, ?)"
        ).use { ps ->
            ps.setLong(1, nextId)
            ps.setString(2, scriptName)
            ps.setString(3, stepName)
            // in UTC, as every instant of the schema: the column stores no time zone
            ps.setObject(4, LocalDateTime.now(ZoneOffset.UTC))
            ps.executeUpdate()
        }
    }

    companion object {
        private val LOG = Log.getLogger("MigrationRunner")
        private const val STEP_PREFIX = "step"

        /** One step at a time in this JVM, whatever the connection. */
        private val STEP_LOCK = ReentrantLock()

        private fun extractStepNumber(method: java.lang.reflect.Method): Int {
            val name = method.name
            val afterPrefix = name.substring(STEP_PREFIX.length)
            val digits = buildString {
                for (ch in afterPrefix) {
                    if (ch.isDigit()) append(ch) else break
                }
            }
            return if (digits.isEmpty()) Int.MAX_VALUE else digits.toInt()
        }
    }
}
