package br.com.wdc.store.scripts.sgbd

import org.jooq.SQLDialect
import java.sql.Connection
import java.sql.SQLException

/**
 * `EN_USER_SESSION.USERNAME` is the login of the session's user, as `EN_USER.USERNAME` is, and takes as many
 * characters (255, as in the Java Store). At 100, a session of a user with a longer login could not be written.
 */
class Migration_0020_SessionLoginAsTheUsers(private val connection: Connection) {

    private val postgres = DBCreate.detectDialect(connection) == SQLDialect.POSTGRES

    @Throws(SQLException::class)
    fun step01_sessionLoginAsTheUsers() {
        val type = if (postgres) "TYPE" else "SET DATA TYPE"
        connection.createStatement().use { stmt ->
            stmt.execute("ALTER TABLE EN_USER_SESSION ALTER COLUMN USERNAME $type VARCHAR(255)")
        }
    }
}
