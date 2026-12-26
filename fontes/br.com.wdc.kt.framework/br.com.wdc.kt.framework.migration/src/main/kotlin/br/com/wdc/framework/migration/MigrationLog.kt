package br.com.wdc.framework.migration

import java.sql.Connection

/**
 * Where the migration steps a database has run are recorded: a table with `ID`, `SCRIPT_NAME`, `STEP_NAME` and
 * `EXECUTED_AT` (UTC), each step once, and the sequence of its ids.
 *
 * The names are unquoted, so each database folds them as it folds the rest of the DDL. [DEFAULT] is
 * `EN_MIGRATION_LOG` with `SQ_MIGRATION_LOG`; [named] takes others, its constraints named after the table
 * (`PK_<table>`, `UK_<table>_STEP`).
 */
data class MigrationLog(val table: String, val sequence: String, val primaryKey: String, val uniqueStep: String) {

    init {
        for (name in listOf(table, sequence, primaryKey, uniqueStep)) {
            require(NAME.matches(name)) { "A name of the migration log is letters, digits and _: $name" }
        }
    }

    /**
     * Makes the table and its sequence, unless there: `IF NOT EXISTS`, since two instances may start together on a
     * database made before the log.
     */
    fun create(connection: Connection) {
        connection.createStatement().use { statement ->
            statement.execute(
                """
                CREATE TABLE IF NOT EXISTS $table (
                    ID BIGINT NOT NULL,
                    SCRIPT_NAME VARCHAR(255) NOT NULL,
                    STEP_NAME VARCHAR(255) NOT NULL,
                    EXECUTED_AT TIMESTAMP NOT NULL,
                    CONSTRAINT $primaryKey PRIMARY KEY (ID),
                    CONSTRAINT $uniqueStep UNIQUE (SCRIPT_NAME, STEP_NAME)
                )""",
            )
            statement.execute("CREATE SEQUENCE IF NOT EXISTS $sequence START WITH 1 INCREMENT BY 1")
        }
    }

    companion object {
        private val NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")

        /** `EN_MIGRATION_LOG`, `SQ_MIGRATION_LOG`, `PK_MIGRATION_LOG`, `UK_MIGRATION_LOG_STEP`. */
        val DEFAULT = MigrationLog("EN_MIGRATION_LOG", "SQ_MIGRATION_LOG", "PK_MIGRATION_LOG", "UK_MIGRATION_LOG_STEP")

        /** A log in [table], its ids from [sequence]. */
        fun named(table: String, sequence: String) = MigrationLog(table, sequence, "PK_$table", "UK_${table}_STEP")
    }
}
