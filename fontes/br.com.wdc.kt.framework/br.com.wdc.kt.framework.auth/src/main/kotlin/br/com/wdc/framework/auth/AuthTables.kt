package br.com.wdc.framework.auth

import br.com.wdc.framework.domain.security.LoginKey
import br.com.wdc.framework.migration.Migration
import java.sql.Connection
import java.time.LocalDateTime
import org.jooq.Field
import org.jooq.Record
import org.jooq.Table
import org.jooq.impl.DSL
import org.jooq.impl.DSL.unquotedName
import org.jooq.impl.SQLDataType

/**
 * The four tables of the sign-in and the sessions, and the migration that makes them ([migration]):
 * - `<prefix>USER_SESSION`: the sessions, who, with which roles, the refresh token, and when the access token expires;
 * - `<prefix>AUTH_NONCE`: the challenges of the sign-ins in flight;
 * - `<prefix>LOGIN_FAILURE`: the failed sign-ins of each login, for the per-account wait;
 * - `<prefix>PERSISTENT_LOGIN`: the persistent sign-ins, each only by the SHA-256 of its token.
 *
 * A session and a persistent sign-in refer to their user, in the application's users table ([usersTable], [usersId]),
 * with no action on delete: the application ends a user's sessions before it deletes the user.
 *
 * The names are unquoted: each database folds them as its DDL does (PostgreSQL to lower case, H2 to upper case). The
 * constraints and indexes are named after the table without the prefix `EN_`, which is the default ([DEFAULT]):
 * `PK_USER_SESSION`, `IX_AUTH_NONCE_EXPIRES`; another prefix stays in their names.
 *
 * @param prefix what each table's name starts with
 * @param usersTable the application's users table, which a session and a persistent sign-in refer to
 * @param usersId its key column
 */
class AuthTables(prefix: String, usersTable: String, usersId: String) {

    val prefix: String = requireName(prefix, allowEmpty = true)
    private val usersTable: String = requireName(usersTable, allowEmpty = false)
    private val usersId: String = requireName(usersId, allowEmpty = false)

    /** The sessions. */
    val userSession = UserSession(this.prefix + "USER_SESSION")

    /** The challenges in flight. */
    val authNonce = AuthNonce(this.prefix + "AUTH_NONCE")

    /** The failed sign-ins of each login. */
    val loginFailure = LoginFailure(this.prefix + "LOGIN_FAILURE")

    /** The persistent sign-ins. */
    val persistentLogin = PersistentLogin(this.prefix + "PERSISTENT_LOGIN")

    /** These tables, the users in `usersTable(usersId)`. */
    fun withUsers(usersTable: String, usersId: String): AuthTables = AuthTables(prefix, usersTable, usersId)

    /**
     * Makes what is missing of the four tables, a step per table, recorded as `AuthTables.step0n_…`: on a database
     * that has them already each step finds them there and is only recorded. An application lists it in its migrations
     * after the step that makes its users table, and before any step of its own that changes these tables.
     */
    fun migration(connection: Connection): Migration = object : Migration {
        // the log keys a migration by its name: tables under another prefix are another migration
        override val name = if (prefix == "EN_") "AuthTables" else "AuthTables_$prefix"

        override fun steps() = listOf(
            Migration.step("step01_loginFailure") { createLoginFailure(connection) },
            Migration.step("step02_userSession") { createUserSession(connection) },
            Migration.step("step03_authNonce") { createAuthNonce(connection) },
            Migration.step("step04_persistentLogin") { createPersistentLogin(connection) },
        )
    }

    // :: The tables
    //
    // Each field is qualified by its table, as the generated classes are: a MERGE or a join names both sides.

    /** `<prefix>USER_SESSION`. */
    class UserSession internal constructor(name: String) {
        val table: Table<Record> = DSL.table(unquotedName(name))
        val sessionId: Field<String> = DSL.field(unquotedName(name, "SESSION_ID"), SQLDataType.VARCHAR(36))
        val userId: Field<Long> = DSL.field(unquotedName(name, "USERID"), SQLDataType.BIGINT)
        val userName: Field<String> = DSL.field(unquotedName(name, "USERNAME"), SQLDataType.VARCHAR(255))
        val roles: Field<String> = DSL.field(unquotedName(name, "ROLES"), SQLDataType.VARCHAR(255))
        val refreshToken: Field<String> = DSL.field(unquotedName(name, "REFRESH_TOKEN"), SQLDataType.VARCHAR(36))
        val expiresAt: Field<LocalDateTime> = DSL.field(unquotedName(name, "EXPIRES_AT"), SQLDataType.LOCALDATETIME)
    }

    /** `<prefix>AUTH_NONCE`. */
    class AuthNonce internal constructor(name: String) {
        val table: Table<Record> = DSL.table(unquotedName(name))
        val nonce: Field<String> = DSL.field(unquotedName(name, "NONCE"), SQLDataType.VARCHAR(NONCE_WIDTH))
        val userName: Field<String> = DSL.field(unquotedName(name, "USERNAME"), SQLDataType.VARCHAR(LoginKey.MAX_LENGTH))
        val expiresAt: Field<LocalDateTime> = DSL.field(unquotedName(name, "EXPIRES_AT"), SQLDataType.LOCALDATETIME)
    }

    /** `<prefix>LOGIN_FAILURE`. */
    class LoginFailure internal constructor(name: String) {
        val table: Table<Record> = DSL.table(unquotedName(name))
        val userName: Field<String> = DSL.field(unquotedName(name, "USERNAME"), SQLDataType.VARCHAR(LoginKey.MAX_LENGTH))
        val failures: Field<Int> = DSL.field(unquotedName(name, "FAILURES"), SQLDataType.INTEGER)
        val lastFailure: Field<LocalDateTime> = DSL.field(unquotedName(name, "LAST_FAILURE"), SQLDataType.LOCALDATETIME)
    }

    /** `<prefix>PERSISTENT_LOGIN`. */
    class PersistentLogin internal constructor(name: String) {
        val table: Table<Record> = DSL.table(unquotedName(name))
        val tokenHash: Field<String> = DSL.field(unquotedName(name, "TOKEN_HASH"), SQLDataType.VARCHAR(64))
        val userId: Field<Long> = DSL.field(unquotedName(name, "USERID"), SQLDataType.BIGINT)
        val stamp: Field<String> = DSL.field(unquotedName(name, "STAMP"), SQLDataType.VARCHAR(64))
        val expiresAt: Field<LocalDateTime> = DSL.field(unquotedName(name, "EXPIRES_AT"), SQLDataType.LOCALDATETIME)
    }

    // :: Internals

    /** What a constraint's or an index's name carries of the table: the default prefix adds nothing. */
    private fun stem(table: String): String = (prefix + table).removePrefix("EN_")

    private fun createLoginFailure(connection: Connection) {
        val name = prefix + "LOGIN_FAILURE"
        val stem = stem("LOGIN_FAILURE")
        connection.run(
            """
            CREATE TABLE IF NOT EXISTS $name (
                USERNAME VARCHAR(${LoginKey.MAX_LENGTH}) NOT NULL,
                FAILURES INT NOT NULL,
                LAST_FAILURE TIMESTAMP NOT NULL,
                CONSTRAINT PK_$stem PRIMARY KEY (USERNAME)
            )""",
            "CREATE INDEX IF NOT EXISTS IX_${stem}_LAST ON $name (LAST_FAILURE)",
        )
    }

    private fun createUserSession(connection: Connection) {
        val name = prefix + "USER_SESSION"
        val stem = stem("USER_SESSION")
        connection.run(
            """
            CREATE TABLE IF NOT EXISTS $name (
                SESSION_ID VARCHAR(36) NOT NULL,
                USERID BIGINT NOT NULL,
                USERNAME VARCHAR(255) NOT NULL,
                ROLES VARCHAR(255),
                REFRESH_TOKEN VARCHAR(36) NOT NULL,
                EXPIRES_AT TIMESTAMP NOT NULL,
                CONSTRAINT PK_$stem PRIMARY KEY (SESSION_ID),
                CONSTRAINT UK_${stem}_REFRESH UNIQUE (REFRESH_TOKEN),
                CONSTRAINT FK_${stem}_USER FOREIGN KEY (USERID) REFERENCES $usersTable($usersId)
            )""",
            "CREATE INDEX IF NOT EXISTS IX_${stem}_EXPIRES ON $name (EXPIRES_AT)",
            // a user's sessions are ended by it
            "CREATE INDEX IF NOT EXISTS IX_${stem}_USER ON $name (USERID)",
        )
    }

    private fun createAuthNonce(connection: Connection) {
        val name = prefix + "AUTH_NONCE"
        val stem = stem("AUTH_NONCE")
        connection.run(
            """
            CREATE TABLE IF NOT EXISTS $name (
                NONCE VARCHAR($NONCE_WIDTH) NOT NULL,
                USERNAME VARCHAR(${LoginKey.MAX_LENGTH}) NOT NULL,
                EXPIRES_AT TIMESTAMP NOT NULL,
                CONSTRAINT PK_$stem PRIMARY KEY (NONCE)
            )""",
            "CREATE INDEX IF NOT EXISTS IX_${stem}_EXPIRES ON $name (EXPIRES_AT)",
        )
    }

    private fun createPersistentLogin(connection: Connection) {
        val name = prefix + "PERSISTENT_LOGIN"
        val stem = stem("PERSISTENT_LOGIN")
        connection.run(
            """
            CREATE TABLE IF NOT EXISTS $name (
                TOKEN_HASH VARCHAR(64) NOT NULL,
                USERID BIGINT NOT NULL,
                STAMP VARCHAR(64) NOT NULL,
                EXPIRES_AT TIMESTAMP NOT NULL,
                CONSTRAINT PK_$stem PRIMARY KEY (TOKEN_HASH),
                CONSTRAINT FK_${stem}_USER FOREIGN KEY (USERID) REFERENCES $usersTable($usersId)
            )""",
            "CREATE INDEX IF NOT EXISTS IX_${stem}_USER ON $name (USERID)",
            "CREATE INDEX IF NOT EXISTS IX_${stem}_EXPIRES ON $name (EXPIRES_AT)",
        )
    }

    companion object {
        // Before DEFAULT: a companion initializes in order, and DEFAULT checks its names with it.
        private val NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")

        /** The prefix `EN_`, and the users in `EN_USER(ID)`. */
        val DEFAULT = AuthTables("EN_", "EN_USER", "ID")

        /**
         * The width of a challenge's nonce: 24 random bytes in Base64 URL are 32 characters, and the column leaves room
         * for a longer one.
         */
        const val NONCE_WIDTH = 64

        /** Tables with this prefix, the users in `EN_USER(ID)`. */
        fun prefixed(prefix: String): AuthTables = AuthTables(prefix, "EN_USER", "ID")

        private fun requireName(name: String, allowEmpty: Boolean): String {
            require((allowEmpty && name.isEmpty()) || NAME.matches(name)) {
                "A name of the auth tables is letters, digits and _: $name"
            }
            return name
        }

        private fun Connection.run(vararg statements: String) {
            createStatement().use { statement -> statements.forEach { statement.execute(it.trimIndent()) } }
        }
    }
}
