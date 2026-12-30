package br.com.wdc.store.test.security

import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.store.persistence.security.StoreAuthUsers
import br.com.wdc.framework.commons.function.Registration
import br.com.wdc.framework.domain.exception.TooManyRequestsException
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.persistence.scheme.tables.references.EN_AUTH_NONCE
import br.com.wdc.store.persistence.scheme.tables.references.EN_LOGIN_FAILURE
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER_SESSION
import br.com.wdc.framework.auth.AccessContextCache
import br.com.wdc.framework.auth.AuthSettings
import br.com.wdc.framework.auth.AuthUser
import br.com.wdc.framework.auth.AuthUsers
import br.com.wdc.framework.auth.AuthenticationServiceImpl
import br.com.wdc.framework.auth.LoginThrottle
import br.com.wdc.framework.auth.NonceStore
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.NeverScheduled
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.extension.RegisterExtension
import br.com.wdc.store.persistence.StoreRepositoryBootstrap.authSettings
import br.com.wdc.store.persistence.StoreRepositoryBootstrap.STORE_DSL

/**
 * What sign-ins leave behind and nobody comes back for — sessions past their window, challenges never answered,
 * failures long forgotten — is dropped by the authentication service's cleanup, and nothing still in use goes with it.
 */
class SignInCleanupTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-sign-in-cleanup")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        private const val SECRET = "sign-in-cleanup-test-secret-0123456789"
    }

    /** An executor that keeps what it was asked to repeat, so the test runs it when it wants. */
    /** Keeps what it is asked to run, and runs it only when the test says. */
    private class KeepingScheduler : ScheduledExecutor {
        val tasks = mutableListOf<() -> Unit>()
        var firstAfter: kotlin.time.Duration? = null
        var every: kotlin.time.Duration? = null
        var removed = false

        override fun execute(command: () -> Unit): Registration = error("not used")
        override fun schedule(command: () -> Unit, delay: kotlin.time.Duration): Registration = error("not used")
        override fun scheduleAtFixedRate(command: () -> Unit, initialDelay: kotlin.time.Duration, period: kotlin.time.Duration): Registration =
            error("not used")

        override fun scheduleWithFixedDelay(command: () -> Unit, initialDelay: kotlin.time.Duration, delay: kotlin.time.Duration): Registration {
            tasks += command
            firstAfter = initialDelay
            every = delay
            return Registration { removed = true }
        }
    }

    /** The Store's users, whose read by key breaks once [broken]: as a database that goes away during a sign-in. */
    private class BreakingUsers(private val users: StoreAuthUsers = StoreAuthUsers()) : AuthUsers by users {
        var broken = false

        override fun byId(userId: Long): AuthUser? {
            check(!broken) { "the users' table went away" }
            return users.byId(userId)
        }
    }

    private fun dsl() = StoreDSLContext.BEAN.get()

    private fun service() = AuthenticationServiceImpl(authSettings(SECRET, NeverScheduled))

    private fun ago(time: Duration): Clock = Clock.fixed(Instant.now().minus(time), ZoneOffset.UTC)

    private fun sessions(clock: Clock = Clock.systemUTC()) = AccessContextCache(authSettings(SECRET, NeverScheduled), clock = clock)

    private fun AccessContextCache.signIn() = createSession(StoreAuthUsers().byId(DBReset.JOHN_DOE_ID)!!)!!

    private fun isStored(sessionId: String): Boolean =
        dsl().fetchCount(EN_USER_SESSION, EN_USER_SESSION.SESSION_ID.eq(sessionId)) == 1

    /** Read from the database, not from the generated classes: those leave the migration log out. */
    private fun tablesOfTheSchema(): Set<String> = dsl().connectionResult { connection ->
        val tables = HashSet<String>()
        // only the current schema counts: on PostgreSQL the same database may hold the tables in another one too
        connection.metaData.getTables(null, connection.schema, "%", arrayOf("TABLE")).use { rs ->
            while (rs.next()) tables.add(rs.getString("TABLE_NAME").uppercase())
        }
        tables
    }

    private fun failuresOf(userName: String): Int =
        dsl().fetchCount(EN_LOGIN_FAILURE, EN_LOGIN_FAILURE.USERNAME.eq(userName))

    @Test
    fun aDatabaseReset_leavesNoFailedSignIn_noChallenge_andNoSession_behind() {
        val session = sessions().signIn()
        val nonce = NonceStore(STORE_DSL).generate("jdoe").nonce
        repeat(6) { LoginThrottle(STORE_DSL).attempt("jdoe") }
        assertFailsWith<TooManyRequestsException>("six attempts in a row make the next one wait") {
            LoginThrottle(STORE_DSL).attempt("jdoe")
        }

        env.resetDatabase()

        assertEquals(0, dsl().fetchCount(EN_LOGIN_FAILURE))
        assertEquals(0, dsl().fetchCount(EN_AUTH_NONCE))
        assertEquals(0, dsl().fetchCount(EN_USER_SESSION))
        assertFalse(isStored(session.sessionId))
        assertNull(NonceStore(STORE_DSL).expiresAt(nonce), "a challenge handed out before the reset cannot be answered after it")
        // the demo user is new again: nobody waits for what was typed wrong before the reset
        LoginThrottle(STORE_DSL).attempt("jdoe")
    }

    @Test
    fun aSessionWhoseMakingFails_isNotLeftOpen() {
        val users = BreakingUsers()
        val cache = AccessContextCache(AuthSettings(users, SECRET, STORE_DSL, NeverScheduled))
        val user = users.byId(DBReset.JOHN_DOE_ID)!!
        val before = dsl().fetchCount(EN_USER_SESSION)

        // the session is stored, and then the user is read again to see it still stands: that read fails
        users.broken = true
        assertFailsWith<IllegalStateException> { cache.createSession(user) }

        assertEquals(before, dsl().fetchCount(EN_USER_SESSION), "the session that was stored is gone")
    }

    @Test
    fun everyTableOfTheSchema_isEitherEmptiedByAReset_orKeptOnPurpose() {
        // a table added later has to be put in one list or the other: what a reset does with it is decided, not forgotten
        val decided = DBReset.CLEARED_TABLES + DBReset.KEPT_TABLES
        assertEquals(decided.size, decided.toSet().size, "a table is in one list only")
        assertEquals(tablesOfTheSchema(), decided.toSet())
    }

    @Test
    fun evictExpired_dropsOldSessions_unansweredChallenges_andForgottenFailures_andNothingElse() {
        val oldSession = sessions(ago(Duration.ofDays(9))).signIn()
        val session = sessions().signIn()
        val oldNonce = NonceStore(STORE_DSL, clock = ago(Duration.ofMinutes(5))).generate("jdoe").nonce
        val nonce = NonceStore(STORE_DSL).generate("jdoe").nonce
        LoginThrottle(STORE_DSL, policy = LoginThrottle.Policy(clock = ago(Duration.ofHours(2)))).attempt("jdoe")
        LoginThrottle(STORE_DSL).attempt("jroe")

        service().evictExpired()

        assertFalse(isStored(oldSession.sessionId), "a session whose refresh token can no longer be used")
        assertTrue(isStored(session.sessionId))
        assertNull(NonceStore(STORE_DSL).expiresAt(oldNonce), "a challenge nobody answered in time")
        assertNotNull(NonceStore(STORE_DSL).expiresAt(nonce))
        assertEquals(0, failuresOf("jdoe"), "a failure older than what the throttle remembers")
        assertEquals(1, failuresOf("jroe"))
    }

    @Test
    fun theService_evictsOnItsScheduler_fromWhenItIsMade_untilItIsClosed() {
        val scheduler = KeepingScheduler()
        val oldSession = sessions(ago(Duration.ofDays(9))).signIn()

        val service = AuthenticationServiceImpl(authSettings(SECRET, scheduler))

        assertEquals(10.minutes, scheduler.firstAfter, "the first run waits 10 minutes")
        assertEquals(1.hours, scheduler.every, "then it runs every hour")
        assertTrue(isStored(oldSession.sessionId), "nothing runs before its time")
        scheduler.tasks.single().invoke()
        assertFalse(isStored(oldSession.sessionId))

        service.close()
        assertTrue(scheduler.removed)
    }
}
