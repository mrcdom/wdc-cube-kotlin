package br.com.wdc.store.test.security

import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.store.persistence.security.StoreAuthUsers
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER_SESSION
import br.com.wdc.framework.auth.AccessContextCache
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.NeverScheduled
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import br.com.wdc.store.persistence.StoreRepositoryBootstrap.authSettings

/** Sessions on the server: the refresh token's window and its single use. */
class SessionSecurityTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-session-security")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        private const val SECRET = "session-security-test-secret-0123456789"
    }

    /** A clock the test moves. */
    private class MovableClock(var now: Instant = Instant.parse("2026-11-24T10:00:00Z")) : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId) = this
        override fun instant() = now
    }

    private fun cache(clock: Clock = Clock.systemUTC()) =
        AccessContextCache(authSettings(SECRET, NeverScheduled), clock = clock)

    private fun storedRefreshToken(sessionId: String): String? =
        StoreDSLContext.BEAN.get().select(EN_USER_SESSION.REFRESH_TOKEN).from(EN_USER_SESSION)
            .where(EN_USER_SESSION.SESSION_ID.eq(sessionId)).fetchOne()?.value1()

    private fun storedSession(sessionId: String): String? =
        StoreDSLContext.BEAN.get().select(EN_USER_SESSION.SESSION_ID).from(EN_USER_SESSION)
            .where(EN_USER_SESSION.SESSION_ID.eq(sessionId)).fetchOne()?.value1()

    @Test
    fun aRefreshToken_worksInsideItsWindow_andNotAfterIt() {
        val clock = MovableClock()
        val cache = cache(clock)
        val first = cache.createSession(StoreAuthUsers().byId(DBReset.JOHN_DOE_ID)!!)!!

        clock.now = clock.now.plus(Duration.ofDays(3))
        val second = cache.refresh(first.refreshToken)
        assertNotNull(second, "three days later, still inside the window")

        // the window counts from the end of the access token the refresh token came with: 30 min + 7 days
        clock.now = clock.now.plus(Duration.ofDays(7)).plus(Duration.ofMinutes(31))
        assertNull(cache.refresh(second!!.refreshToken), "past its window, the refresh token is refused")
        assertNull(storedSession(second.sessionId), "and its session is gone")
    }

    /** Runs [refresh] on [callers] threads at once and returns what each got. */
    private fun <T> together(callers: Int, refresh: (Int) -> T): List<T> {
        val pool = Executors.newFixedThreadPool(callers)
        try {
            val start = CountDownLatch(1)
            val results = (0 until callers).map { i -> pool.submit<T> { start.await(); refresh(i) } }
            start.countDown()
            return results.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun aRefreshToken_isSpentOnce_evenByCallsThatArriveTogether() {
        val cache = cache()
        val first = cache.createSession(StoreAuthUsers().byId(DBReset.JOHN_DOE_ID)!!)!!

        val sessions = together(8) { cache.refresh(first.refreshToken) }.filterNotNull()

        assertEquals(1, sessions.size, "one call spends the token; the others get nothing")
        assertEquals(first.sessionId, sessions.single().sessionId, "the same session, renewed")
        assertEquals(sessions.single().refreshToken, storedRefreshToken(first.sessionId), "with the winner's refresh token")
    }

    @Test
    fun aRefreshToken_isSpentOnce_acrossInstances() {
        val instances = listOf(cache(), cache())
        val first = instances[0].createSession(StoreAuthUsers().byId(DBReset.JOHN_DOE_ID)!!)!!

        // the second instance knows the session only from the database
        val sessions = together(8) { i -> instances[i % 2].refresh(first.refreshToken) }.filterNotNull()

        assertEquals(1, sessions.size, "the database decides: one instance spends the token")
    }

    @Test
    fun evictExpired_dropsTheSessionsPastTheirWindow_fromTheDatabase() {
        val clock = MovableClock()
        val cache = cache(clock)
        val session = cache.createSession(StoreAuthUsers().byId(DBReset.JOHN_DOE_ID)!!)!!

        clock.now = clock.now.plus(Duration.ofDays(8))
        cache.evictExpired()

        assertNull(storedSession(session.sessionId))
    }
}

/** The session's actions are public (no token yet), so they have a limit of their own, per client address and minute. */
class SessionAddressLimitTest {

    companion object {
        init {
            StoreConfig.Internals.setAuthRequestsPerMinute(3)
        }

        private val env = RestTestEnvironment("wedocode-store-auth-rate-limit", jwtSecret = "auth-rate-limit-secret-0123456789")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        @JvmStatic
        @AfterAll
        fun restore() {
            StoreConfig.Internals.setAuthRequestsPerMinute(60)
        }
    }

    @Test
    fun aboveTheLimit_theChallengeAnswers429_withRetryAfter() {
        val client = HttpClient.newHttpClient()
        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:${env.port}/api/auth/challenge"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("""{"userName":"admin"}"""))
            .build()
        // the count is per clock minute: too close to its end, wait for the next one
        val intoTheMinute = System.currentTimeMillis() % 60_000
        if (intoTheMinute > 50_000) Thread.sleep(60_000 - intoTheMinute + 100)
        val statuses = (1..4).map { client.send(request, HttpResponse.BodyHandlers.ofString()) }
        assertEquals(listOf(200, 200, 200, 429), statuses.map { it.statusCode() })
        assertTrue(statuses.last().headers().firstValue("Retry-After").isPresent)
    }
}
