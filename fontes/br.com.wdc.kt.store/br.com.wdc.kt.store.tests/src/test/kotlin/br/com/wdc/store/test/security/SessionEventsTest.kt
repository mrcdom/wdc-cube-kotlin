package br.com.wdc.store.test.security

import br.com.wdc.framework.api.security.JceCryptoProvider
import br.com.wdc.framework.api.security.Scram
import br.com.wdc.framework.domain.security.AuthResult
import br.com.wdc.framework.domain.security.AuthenticationService
import br.com.wdc.store.domain.security.respond
import br.com.wdc.framework.auth.AuthenticationServiceImpl
import br.com.wdc.store.persistence.security.PostgresSessionEvents
import br.com.wdc.framework.auth.SessionEvents
import br.com.wdc.store.test.util.NeverScheduled
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestDatabase
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.fail
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.extension.RegisterExtension
import br.com.wdc.store.persistence.StoreRepositoryBootstrap.authSettings

/**
 * Two backend instances on the same database: a session ended on one stops being accepted by the other, which had
 * already read it into memory. The environment's service is instance A; the test makes instance B.
 */
class SessionEventsTest {

    companion object {
        private const val SECRET = "session-events-secret-0123456789-012345"

        private val env = RestTestEnvironment("wedocode-store-session-events", jwtSecret = SECRET)

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    private suspend fun signIn(service: AuthenticationService): AuthResult {
        val challenge = service.challenge("jdoe")
        val proof = Scram(JceCryptoProvider()).respond("jdoe", "jdoe", challenge).proof
        return service.login(
            userName = "jdoe",
            proof = proof,
            nonce = challenge.nonce,
        ) ?: fail("jdoe could not sign in")
    }

    @Test
    fun aSessionEndedOnOneInstance_isRefusedByAnother_soon(): Unit = runBlocking {
        assumeTrue(TestDatabase.postgres, "LISTEN/NOTIFY: PostgreSQL only")
        val instanceA = AuthenticationService.BEAN.get()
        PostgresSessionEvents(env.dataSource).start().use { events ->
            val instanceB = AuthenticationServiceImpl(authSettings(SECRET, NeverScheduled).withEvents(events))
            delay(500) // B's listener is on

            val session = signIn(instanceA)
            assertNotNull(instanceB.resolveToken(session.accessToken), "B reads the session, and keeps it")

            instanceA.logout(session.refreshToken)

            repeat(50) {
                if (instanceB.resolveToken(session.accessToken) == null) return@runBlocking
                delay(100)
            }
            fail("B still accepts a session A ended, 5 seconds later")
        }
    }

    @Test
    fun withoutEvents_anotherInstanceKeepsAcceptingIt(): Unit = runBlocking {
        // why the events exist: with none, B keeps the session in memory after A ended it
        val instanceA = AuthenticationService.BEAN.get()
        val instanceB = AuthenticationServiceImpl(authSettings(SECRET, NeverScheduled).withEvents(SessionEvents.LOCAL))
        val session = signIn(instanceA)
        assertNotNull(instanceB.resolveToken(session.accessToken))

        instanceA.logout(session.refreshToken)
        delay(1_000)

        assertNotNull(instanceB.resolveToken(session.accessToken), "kept from memory: the gap the events close")
    }
}
