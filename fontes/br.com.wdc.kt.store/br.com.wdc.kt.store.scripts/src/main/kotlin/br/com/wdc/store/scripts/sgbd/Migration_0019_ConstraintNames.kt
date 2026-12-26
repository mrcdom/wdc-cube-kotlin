package br.com.wdc.store.scripts.sgbd

import br.com.wdc.framework.migration.Migration
import org.jooq.SQLDialect
import java.sql.Connection
import java.sql.SQLException

/**
 * The constraints are named by kind and whole table: `UK_<table>_<what>` for a unique key and `FK_<table>_<table>` for a
 * foreign key, with the table's whole name. `EN_USER_SESSION.ROLES` holds role names, as `EN_USER.ROLES` does, and
 * takes as many (255). And the migration log refuses the same step twice (`UK_MIGRATION_LOG_STEP`).
 */
class Migration_0019_ConstraintNames(private val connection: Connection) : Migration {

    override fun steps() = listOf(
        Migration.step("step01_renameTheConstraints") { step01_renameTheConstraints() },
        Migration.step("step02_sessionRolesAsTheUsers") { step02_sessionRolesAsTheUsers() },
        Migration.step("step03_oneLogLinePerStep") { step03_oneLogLinePerStep() },
    )

    private val postgres = DBCreate.detectDialect(connection) == SQLDialect.POSTGRES

    @Throws(SQLException::class)
    private fun step01_renameTheConstraints() {
        connection.createStatement().use { stmt ->
            for ((table, old, new) in RENAMES) {
                if (hasConstraint(table, old) && !hasConstraint(table, new)) {
                    stmt.execute("ALTER TABLE $table RENAME CONSTRAINT $old TO $new")
                }
            }
        }
    }

    @Throws(SQLException::class)
    private fun step02_sessionRolesAsTheUsers() {
        val type = if (postgres) "TYPE" else "SET DATA TYPE"
        connection.createStatement().use { stmt ->
            stmt.execute("ALTER TABLE EN_USER_SESSION ALTER COLUMN ROLES $type VARCHAR(255)")
        }
    }

    @Throws(SQLException::class)
    private fun step03_oneLogLinePerStep() {
        if (hasConstraint("EN_MIGRATION_LOG", "UK_MIGRATION_LOG_STEP")) return
        connection.createStatement().use { stmt ->
            // a step logged twice (two runners at once, before the log was locked) keeps its first line
            stmt.execute(
                """
                DELETE FROM EN_MIGRATION_LOG WHERE ID NOT IN (
                    SELECT MIN(ID) FROM EN_MIGRATION_LOG GROUP BY SCRIPT_NAME, STEP_NAME
                )
                """.trimIndent()
            )
            stmt.execute("ALTER TABLE EN_MIGRATION_LOG ADD CONSTRAINT UK_MIGRATION_LOG_STEP UNIQUE (SCRIPT_NAME, STEP_NAME)")
        }
    }

    private fun hasConstraint(table: String, name: String): Boolean =
        hasConstraint(connection, table, name)

    internal companion object {
        /** The table, the name an earlier version gave the constraint, and its name now. */
        val RENAMES = listOf(
            Triple("EN_USER", "UQ_USER_USERNAME_KEY", "UK_USER_LOGIN"),
            Triple("EN_PURCHASE", "UQ_PURCHASE_CHECKOUT", "UK_PURCHASE_CHECKOUT"),
            Triple("EN_USER_SESSION", "UQ_US_REFRESH", "UK_USER_SESSION_REFRESH"),
            Triple("EN_USER_SESSION", "FK_US_USER", "FK_USER_SESSION_USER"),
            Triple("EN_USER_INTENT_SECRET", "FK_UIS_USER", "FK_USER_INTENT_SECRET_USER"),
            Triple("EN_PERSISTENT_LOGIN", "FK_PL_USER", "FK_PERSISTENT_LOGIN_USER"),
        )

        /** Whether [table] of the schema in use has a constraint called [name] (H2 and PostgreSQL alike). */
        fun hasConstraint(connection: Connection, table: String, name: String): Boolean =
            // only the current schema counts: on PostgreSQL the same database may have another one with the same tables
            connection.prepareStatement(
                """
                SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS
                WHERE UPPER(TABLE_SCHEMA) = UPPER(?) AND UPPER(TABLE_NAME) = ? AND UPPER(CONSTRAINT_NAME) = ?
                """.trimIndent()
            ).use { ps ->
                ps.setString(1, connection.schema)
                ps.setString(2, table.uppercase())
                ps.setString(3, name.uppercase())
                ps.executeQuery().use { rs -> rs.next() && rs.getInt(1) > 0 }
            }
    }
}
