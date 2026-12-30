package br.com.wdc.store.scripts.sgbd

import br.com.wdc.framework.migration.Migration
import br.com.wdc.framework.domain.security.LoginKey
import java.sql.Connection
import java.sql.SQLException

/**
 * A login is one user's: `EN_USER` gets `USERNAME_KEY`, the login as a sign-in compares it ([LoginKey] — without the
 * white space around it, in lower case), and the database keeps it unique.
 *
 * Until now nothing kept two users from having the same login, and a sign-in took whichever the database found first.
 * The key is worked out here, by the same function the repository and the sign-in use, not by the database: H2 and
 * PostgreSQL do not agree on what lower case is for every text, and the key must be the same wherever the data lives.
 *
 * **Two existing logins with the same key stop the migration**, before it changes anything: which of the two users
 * keeps the login is not for a script to choose. The message names them; change one and start again.
 */
class Migration_0012_UniqueLoginKey(private val connection: Connection) : Migration {

    override fun steps() = listOf(
        Migration.step("step01_addTheLoginKeyColumn") { step01_addTheLoginKeyColumn() },
        Migration.step("step02_fillTheLoginKeys") { step02_fillTheLoginKeys() },
        Migration.step("step03_requireTheKeyAndKeepItUnique") { step03_requireTheKeyAndKeepItUnique() },
    )

    @Throws(SQLException::class)
    private fun step01_addTheLoginKeyColumn() {
        refuseLoginsWithTheSameKey(soFar = "Nothing was changed.")
        connection.createStatement().use { stmt ->
            stmt.execute("ALTER TABLE EN_USER ADD COLUMN IF NOT EXISTS USERNAME_KEY VARCHAR(${LoginKey.COLUMN_WIDTH})")
        }
    }

    @Throws(SQLException::class)
    private fun step02_fillTheLoginKeys() {
        val logins = logins()
        connection.prepareStatement("UPDATE EN_USER SET USERNAME_KEY = ? WHERE ID = ?").use { ps ->
            for ((id, userName) in logins) {
                ps.setString(1, LoginKey.of(userName))
                ps.setLong(2, id)
                ps.executeUpdate()
            }
        }
    }

    @Throws(SQLException::class)
    private fun step03_requireTheKeyAndKeepItUnique() {
        // asked again: a user written between the steps (another instance still running the previous version)
        refuseLoginsWithTheSameKey(soFar = "The key was added and filled; it is not unique yet.")
        connection.createStatement().use { stmt ->
            stmt.execute("ALTER TABLE EN_USER ALTER COLUMN USERNAME_KEY SET NOT NULL")
            if (!hasTheUniqueConstraint() && !Migration_0019_ConstraintNames.hasConstraint(connection, "EN_USER", "UK_USER_LOGIN")) {
                stmt.execute("ALTER TABLE EN_USER ADD CONSTRAINT $UNIQUE_CONSTRAINT UNIQUE (USERNAME_KEY)")
            }
        }
    }

    /** Each user's id and login, in the order of the ids. */
    private fun logins(): List<Pair<Long, String>> =
        connection.createStatement().use { stmt ->
            stmt.executeQuery("SELECT ID, USERNAME FROM EN_USER ORDER BY ID").use { rs ->
                buildList { while (rs.next()) add(rs.getLong(1) to rs.getString(2)) }
            }
        }

    /** @param soFar what the migration did before stopping, told to whoever reads the failure */
    private fun refuseLoginsWithTheSameKey(soFar: String) {
        val sameKey = logins().groupBy { (_, userName) -> LoginKey.of(userName) }.values.filter { it.size > 1 }
        if (sameKey.isEmpty()) return
        val named = sameKey.joinToString("; ") { users -> users.joinToString(" and ") { (id, userName) -> "'$userName' (id $id)" } }
        throw SQLException(
            "Users with the same login, once upper and lower case and the spaces around it are left aside: $named. " +
                "A login must be one user's: change or remove one of each and start again. $soFar"
        )
    }

    private fun hasTheUniqueConstraint(): Boolean =
        // only the current schema counts: on PostgreSQL the same database may have another one with the same tables
        connection.prepareStatement(
            """
            SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS
            WHERE UPPER(TABLE_SCHEMA) = UPPER(?) AND UPPER(TABLE_NAME) = 'EN_USER' AND UPPER(CONSTRAINT_NAME) = '$UNIQUE_CONSTRAINT'
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, connection.schema)
            ps.executeQuery().use { rs -> rs.next() && rs.getInt(1) > 0 }
        }

    private companion object {
        const val UNIQUE_CONSTRAINT = "UQ_USER_USERNAME_KEY"
    }
}
