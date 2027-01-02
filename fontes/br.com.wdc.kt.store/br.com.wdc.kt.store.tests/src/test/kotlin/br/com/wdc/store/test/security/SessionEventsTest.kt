package br.com.wdc.store.test.security

import br.com.wdc.framework.api.security.JceCryptoProvider
import br.com.wdc.framework.api.security.Scram
import br.com.wdc.framework.domain.security.AuthResult
import br.com.wdc.framework.domain.security.AuthenticationService
import br.com.wdc.store.test.util.respond
import br.com.wdc.framework.auth.AuthenticationServiceImpl
import br.com.wdc.framework.auth.SessionEvents
import br.com.wdc.store.test.util.NeverScheduled
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.fail
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.extension.RegisterExtension
import br.com.wdc.store.persistence.StoreRepositoryBootstrap.authSettings
import br.com.wdc.store.test.util.inRealTime

/**
 * Two backend instances on the same database, with no mesh between them: a session ended on one is still accepted by
 * the other, which had already read it into memory, until its access token expires. The mesh tells it
 * (`ClusterMeshTest`). The environment's service is instance A; the test makes instance B.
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
    fun withoutEvents_anotherInstanceKeepsAcceptingIt() = runTest {
        // why the events exist: with none, B keeps the session in memory after A ended it
        val instanceA = AuthenticationService.BEAN.get()
        val instanceB = AuthenticationServiceImpl(authSettings(SECRET, NeverScheduled).withEvents(SessionEvents.NONE))
        val session = signIn(instanceA)
        assertNotNull(instanceB.resolveToken(session.accessToken))

        instanceA.logout(session.refreshToken)
        inRealTime { delay(1_000) }

        assertNotNull(instanceB.resolveToken(session.accessToken), "kept from memory: the gap the events close")
    }
}
