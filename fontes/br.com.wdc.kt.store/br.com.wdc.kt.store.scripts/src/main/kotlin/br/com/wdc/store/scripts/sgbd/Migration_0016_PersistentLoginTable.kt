package br.com.wdc.store.scripts.sgbd

import br.com.wdc.framework.migration.Migration
import java.sql.Connection
import java.sql.SQLException

/** The DDL of `EN_PERSISTENT_LOGIN`, shared by [DBCreate] and the migration that brings it to older databases. */
internal const val PERSISTENT_LOGIN_TABLE = """
    CREATE TABLE IF NOT EXISTS EN_PERSISTENT_LOGIN (
        TOKEN_HASH VARCHAR(64) NOT NULL,
        USERID BIGINT NOT NULL,
        STAMP VARCHAR(64) NOT NULL,
        EXPIRES_AT TIMESTAMP NOT NULL,
        CONSTRAINT PK_PERSISTENT_LOGIN PRIMARY KEY (TOKEN_HASH),
        CONSTRAINT FK_PERSISTENT_LOGIN_USER FOREIGN KEY (USERID) REFERENCES EN_USER(ID)
    )"""

/** A user's persistent sign-ins are removed by it, when the user changes or goes. */
internal const val PERSISTENT_LOGIN_INDEX =
    "CREATE INDEX IF NOT EXISTS IX_PERSISTENT_LOGIN_USER ON EN_PERSISTENT_LOGIN (USERID)"

/**
 * `EN_PERSISTENT_LOGIN`: the persistent sign-ins a client keeps between runs, each a random token the server knows
 * only by its SHA-256 (`TOKEN_HASH`). The row says whose it is, what the user was when it was given (`STAMP`, never
 * sent to anyone) and until when it is good (`EXPIRES_AT`, in UTC). A sign-out removes its row; a change of the
 * login, the roles or the password removes all the user's rows.
 */
class Migration_0016_PersistentLoginTable(private val connection: Connection) : Migration {

    override fun steps() = listOf(
        Migration.step("step01_createThePersistentLoginTable") { step01_createThePersistentLoginTable() },
    )

    @Throws(SQLException::class)
    private fun step01_createThePersistentLoginTable() {
        connection.createStatement().use { stmt ->
            stmt.execute(PERSISTENT_LOGIN_TABLE)
            stmt.execute(PERSISTENT_LOGIN_INDEX)
        }
    }
}
