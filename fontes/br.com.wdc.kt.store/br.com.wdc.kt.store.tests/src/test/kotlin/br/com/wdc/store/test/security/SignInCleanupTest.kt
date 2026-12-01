package br.com.wdc.store.test.security

import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.persistence.scheme.tables.references.EN_AUTH_NONCE
import br.com.wdc.store.persistence.scheme.tables.references.EN_LOGIN_FAILURE
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER_SESSION
import br.com.wdc.store.persistence.security.AccessContextCache
import br.com.wdc.store.persistence.security.AuthenticationServiceImpl
import br.com.wdc.store.persistence.security.IntentSecretStore
import br.com.wdc.store.persistence.security.LoginThrottle
import br.com.wdc.store.persistence.security.NonceStore
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.extension.RegisterExtension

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
    private class KeepingExecutor : ScheduledThreadPoolExecutor(1) {
        val tasks = mutableListOf<Runnable>()
        val futures = mutableListOf<ScheduledFuture<*>>()
        var everySeconds = -1L

        override fun scheduleWithFixedDelay(command: Runnable, initialDelay: Long, delay: Long, unit: TimeUnit): ScheduledFuture<*> {
            tasks += command
            everySeconds = unit.toSeconds(delay)
            return super.scheduleWithFixedDelay(command, initialDelay, delay, unit).also { futures += it }
        }
    }

    private fun dsl() = StoreDSLContext.BEAN.get()

    private fun service() = AuthenticationServiceImpl(
        rawUserRepo = env.userRepo,
        jwtSecret = SECRET,
    )

    private fun ago(time: Duration): Clock = Clock.fixed(Instant.now().minus(time), ZoneOffset.UTC)

    private fun sessions(clock: Clock = Clock.systemUTC()) = AccessContextCache(
        jwtSecret = SECRET,
        intentSecretStore = IntentSecretStore(),
        clock = clock,
    )

    private fun AccessContextCache.signIn() = createSession(
        userId = DBReset.FULANO_ID,
        userName = "fulano",
        roles = setOf("CUSTOMER"),
    )!!

    private fun isStored(sessionId: String): Boolean =
        dsl().fetchCount(EN_USER_SESSION, EN_USER_SESSION.SESSION_ID.eq(sessionId)) == 1

    private fun failuresOf(userName: String): Int =
        dsl().fetchCount(EN_LOGIN_FAILURE, EN_LOGIN_FAILURE.USERNAME.eq(userName))

    @BeforeTest
    fun nothingLeftBehind() {
        dsl().deleteFrom(EN_USER_SESSION).execute()
        dsl().deleteFrom(EN_AUTH_NONCE).execute()
        dsl().deleteFrom(EN_LOGIN_FAILURE).execute()
    }

    @Test
    fun evictExpired_dropsOldSessions_unansweredChallenges_andForgottenFailures_andNothingElse() {
        val oldSession = sessions(ago(Duration.ofDays(9))).signIn()
        val session = sessions().signIn()
        val oldNonce = NonceStore(ago(Duration.ofMinutes(5))).generate("fulano")
        val nonce = NonceStore().generate("fulano")
        LoginThrottle(clock = ago(Duration.ofHours(2))).failed("fulano")
        LoginThrottle().failed("beotrano")

        service().evictExpired()

        assertFalse(isStored(oldSession.sessionId), "a session whose refresh token can no longer be used")
        assertTrue(isStored(session.sessionId))
        assertNull(NonceStore().expiresAt(oldNonce), "a challenge nobody answered in time")
        assertNotNull(NonceStore().expiresAt(nonce))
        assertEquals(0, failuresOf("fulano"), "a failure older than what the throttle remembers")
        assertEquals(1, failuresOf("beotrano"))
    }

    @Test
    fun startCleanup_repeatsTheEvictionOnTheExecutor_untilClosed() {
        val executor = KeepingExecutor()
        try {
            val oldSession = sessions(ago(Duration.ofDays(9))).signIn()

            val cleanup = service().startCleanup(
                executor = executor,
                intervalSeconds = 3600,
            )

            assertEquals(3600L, executor.everySeconds)
            assertTrue(isStored(oldSession.sessionId), "nothing runs before its time")
            executor.tasks.single().run()
            assertFalse(isStored(oldSession.sessionId))

            cleanup.close()
            assertTrue(executor.futures.single().isCancelled)
        } finally {
            executor.shutdownNow()
        }
    }
}
