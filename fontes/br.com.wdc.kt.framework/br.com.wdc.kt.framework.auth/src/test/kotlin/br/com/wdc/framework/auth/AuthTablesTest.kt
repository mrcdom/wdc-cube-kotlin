package br.com.wdc.framework.auth

import br.com.wdc.framework.migration.MigrationLog
import br.com.wdc.framework.migration.MigrationRunner
import java.sql.Connection
import java.sql.DriverManager
import java.time.Instant
import java.time.LocalDateTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.jooq.DSLContext
import org.jooq.SQLDialect
import org.jooq.exception.DataAccessException
import org.jooq.impl.DSL

/** The tables of sign-in and sessions: made by their migration, under the names the application chose. */
class AuthTablesTest {

    private lateinit var connection: Connection
    private lateinit var dsl: DSLContext

    @BeforeTest
    fun open() {
        connection = DriverManager.getConnection("jdbc:h2:mem:auth_${System.nanoTime()}", "sa", "")
        dsl = DSL.using(connection, SQLDialect.H2)
        MigrationLog.DEFAULT.create(connection)
    }

    @AfterTest
    fun close() {
        connection.close()
    }

    private fun tables(): Set<String> = dsl.meta().tables.map { it.name.uppercase() }.toSet()

    @Test
    fun theMigration_makesTheFourTables_onceEvenWhenListedAgain() {
        dsl.execute("CREATE TABLE EN_USER (ID BIGINT PRIMARY KEY)")
        val runner = MigrationRunner(connection)

        runner.run(AuthTables.DEFAULT.migration(connection))
        runner.run(AuthTables.DEFAULT.migration(connection))

        assertTrue(tables().containsAll(setOf("EN_USER_SESSION", "EN_AUTH_NONCE", "EN_LOGIN_FAILURE", "EN_PERSISTENT_LOGIN")))
        assertEquals(4, runner.executedSteps("AuthTables").size)
    }

    @Test
    fun onADatabaseThatHasTheTables_theStepsAreOnlyRecorded() {
        dsl.execute("CREATE TABLE EN_USER (ID BIGINT PRIMARY KEY)")
        // made before, by the application itself: the migration keeps them as they are
        dsl.execute(
            "CREATE TABLE EN_AUTH_NONCE (NONCE VARCHAR(64) PRIMARY KEY, USERNAME VARCHAR(100) NOT NULL, " +
                "EXPIRES_AT TIMESTAMP NOT NULL, KEPT INT)",
        )

        MigrationRunner(connection).run(AuthTables.DEFAULT.migration(connection))

        val kept = DSL.field("TABLE_NAME").eq("EN_AUTH_NONCE").and(DSL.field("COLUMN_NAME").eq("KEPT"))
        assertEquals(1, dsl.fetchCount(DSL.table("INFORMATION_SCHEMA.COLUMNS"), kept))
    }

    @Test
    fun anotherPrefixAndUsersTable_nameTheTables_andTheSessionsReferToTheUsers() {
        dsl.execute("CREATE TABLE PS_ACCOUNT (ACCOUNT_ID BIGINT PRIMARY KEY)")
        dsl.execute("INSERT INTO PS_ACCOUNT VALUES (7)")
        val tables = AuthTables.prefixed("PS_").withUsers("PS_ACCOUNT", "ACCOUNT_ID")

        MigrationRunner(connection).run(tables.migration(connection))

        assertTrue(tables().containsAll(setOf("PS_USER_SESSION", "PS_AUTH_NONCE", "PS_LOGIN_FAILURE", "PS_PERSISTENT_LOGIN")))
        assertFalse("EN_USER_SESSION" in tables())
        val t = tables.userSession
        fun insert(sessionId: String, userId: Long) = dsl.insertInto(t.table, t.sessionId, t.userId, t.userName, t.refreshToken, t.expiresAt)
            .values(sessionId, userId, "jdoe", "r-$sessionId", LocalDateTime.now())
            .execute()
        insert("s-1", 7)
        assertFailsWith<DataAccessException>("a session of no user is refused") { insert("s-2", 8) }
    }

    @Test
    fun twoPrefixesInOneDatabase_areTwoMigrations_eachWithItsTables() {
        dsl.execute("CREATE TABLE EN_USER (ID BIGINT PRIMARY KEY)")
        val runner = MigrationRunner(connection)

        runner.run(AuthTables.DEFAULT.migration(connection))
        runner.run(AuthTables.prefixed("PS_").migration(connection))

        assertTrue(tables().containsAll(setOf("EN_USER_SESSION", "PS_USER_SESSION", "PS_AUTH_NONCE", "PS_LOGIN_FAILURE", "PS_PERSISTENT_LOGIN")))
    }

    @Test
    fun theStores_workOnTheTablesByTheirNames() {
        dsl.execute("CREATE TABLE PS_ACCOUNT (ACCOUNT_ID BIGINT PRIMARY KEY)")
        val tables = AuthTables.prefixed("PS_").withUsers("PS_ACCOUNT", "ACCOUNT_ID")
        MigrationRunner(connection).run(tables.migration(connection))
        val nonces = NonceStore({ dsl }, tables)

        val issued = nonces.generate("jdoe").nonce

        assertTrue(nonces.consume(issued, "jdoe"))
        assertFalse(nonces.consume(issued, "jdoe"), "a nonce is spent once")
    }

    @Test
    fun aSessionReadBack_fromTheDatabase_isTheOneWritten() {
        dsl.execute("CREATE TABLE PS_ACCOUNT (ACCOUNT_ID BIGINT PRIMARY KEY)")
        dsl.execute("INSERT INTO PS_ACCOUNT VALUES (7)")
        val tables = AuthTables.prefixed("PS_").withUsers("PS_ACCOUNT", "ACCOUNT_ID")
        MigrationRunner(connection).run(tables.migration(connection))
        val sessions = SessionStore({ dsl }, tables)
        val expiresAt = Instant.parse("2026-12-26T12:30:00Z")

        sessions.save(AccessContext("s-1", 7, "jdoe", setOf("ADMIN", "CUSTOMER"), expiresAt, "r-1"))

        for (read in listOf(sessions.findBySessionId("s-1"), sessions.findByRefreshToken("r-1"))) {
            assertNotNull(read)
            assertEquals("s-1", read.sessionId)
            assertEquals(7L, read.userId)
            assertEquals("jdoe", read.userName)
            assertEquals(setOf("ADMIN", "CUSTOMER"), read.roles)
            assertEquals(expiresAt, read.expiresAt)
            assertEquals("r-1", read.refreshToken)
        }
    }

    @Test
    fun aNameThatIsNotLettersDigitsAndUnderscores_isRefused() {
        assertFailsWith<IllegalArgumentException> { AuthTables.prefixed("PS; DROP TABLE X; --") }
        // no prefix would name the constraints and indexes as `EN_` does
        assertFailsWith<IllegalArgumentException> { AuthTables.prefixed("") }
        assertFailsWith<IllegalArgumentException> { AuthTables.DEFAULT.withUsers("EN_USER", "ID)") }
    }
}
