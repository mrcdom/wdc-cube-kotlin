package br.com.wdc.store.scripts.sgbd

import br.com.wdc.framework.migration.Migration
import org.jooq.SQLDialect
import java.sql.Connection
import java.sql.SQLException

/**
 * `EN_USER_SESSION.PERMISSIONS` is `ROLES`: what it holds are the user's role names, as in `EN_USER`. And an index on
 * each expiry the purges delete by — the sessions', the persistent sign-ins', the sign-in challenges' and the failed
 * sign-ins' — so a purge reads only what it deletes.
 */
class Migration_0018_SessionRolesAndExpiryIndexes(private val connection: Connection) : Migration {

    override fun steps() = listOf(
        Migration.step("step01_renameTheSessionPermissionsToRoles") { step01_renameTheSessionPermissionsToRoles() },
        Migration.step("step02_indexTheExpiries") { step02_indexTheExpiries() },
    )

    @Throws(SQLException::class)
    private fun step01_renameTheSessionPermissionsToRoles() {
        if (!hasColumn("EN_USER_SESSION", "PERMISSIONS")) return
        connection.createStatement().use { stmt ->
            stmt.execute("ALTER TABLE EN_USER_SESSION RENAME COLUMN PERMISSIONS TO ROLES")
        }
    }

    @Throws(SQLException::class)
    private fun step02_indexTheExpiries() {
        connection.createStatement().use { stmt ->
            for (index in EXPIRY_INDEXES) {
                stmt.execute("CREATE INDEX IF NOT EXISTS $index")
            }
        }
    }

    private fun hasColumn(table: String, column: String): Boolean {
        val meta = connection.metaData
        // on PostgreSQL only the schema in use: the same database may hold another schema with the same tables
        val schema = if (DBCreate.detectDialect(connection) == SQLDialect.POSTGRES) connection.schema else null
        // H2 keeps the names in upper case, PostgreSQL in lower case
        for ((t, c) in listOf(table to column, table.lowercase() to column.lowercase())) {
            meta.getColumns(null, schema, t, c).use { if (it.next()) return true }
        }
        return false
    }

    internal companion object {
        val EXPIRY_INDEXES = listOf(
            "IX_USER_SESSION_EXPIRES ON EN_USER_SESSION (EXPIRES_AT)",
            "IX_PERSISTENT_LOGIN_EXPIRES ON EN_PERSISTENT_LOGIN (EXPIRES_AT)",
            "IX_AUTH_NONCE_EXPIRES ON EN_AUTH_NONCE (EXPIRES_AT)",
            "IX_LOGIN_FAILURE_LAST ON EN_LOGIN_FAILURE (LAST_FAILURE)",
        )
    }
}
