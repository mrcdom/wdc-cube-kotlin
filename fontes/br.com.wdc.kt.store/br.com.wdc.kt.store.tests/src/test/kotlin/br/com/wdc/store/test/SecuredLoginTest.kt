package br.com.wdc.store.test

import br.com.wdc.store.domain.user.UserRepository
import br.com.wdc.store.domain.user.UserCriteria
import br.com.wdc.framework.api.server.LocalActionRunner
import br.com.wdc.store.api.impl.StoreApiImpls
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.session.SessionStructs
import br.com.wdc.framework.api.session.UserSession
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * Login through the presentation's session **with security on**, as the remote view server runs it — the session's
 * actions in the same process: challenge, SCRAM proof, JWT and the user's name.
 */
class SecuredLoginTest {

    companion object {
        private val env = TestEnvironment("wedocode-store-secured-login", jwtSecret = "test-secret-with-enough-length-0123456789")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    private fun login(userName: String, password: String = userName) = runBlocking {
        UserSession { LocalActionRunner(StoreApiImpls.REGISTRY.get()!!.invoker(), throughCodecs = true) }
            .signIn(userName, password).user
    }

    /** The code a sign-in of [userName] is refused with. */
    private fun refusal(userName: String, password: String) = runBlocking {
        val session = UserSession { LocalActionRunner(StoreApiImpls.REGISTRY.get()!!.invoker(), throughCodecs = true) }
        assertThrows(ApiException::class.java) { runBlocking { session.signIn(userName, password) } }.error
    }

    @Test
    fun admin_logsIn() {
        val subject = login("admin")
        assertEquals(DBReset.ADMIN_ID, subject.id)
        assertEquals("John Smith", subject.name)
    }

    @Test
    fun customer_logsIn() {
        val subject = login("jdoe")
        assertEquals(DBReset.JOHN_DOE_ID, subject.id)
        assertEquals("John Doe", subject.name)
    }

    @Test
    fun customerWhoseDigestHasTheSignBit_logsIn() {
        val subject = login("jroe")
        assertEquals(DBReset.JANE_ROE_ID, subject.id)
    }

    @Test
    fun repositoriesInsideTheServer_areNotRestricted_theApiIs() = runTest {
        // Inside the server, the caller of the repository is the presentation, and it is the one that asks only for
        // what belongs to the user. Access control lives at the HTTP boundary (see the SecuredRest* tests).
        login("jdoe")
        assertEquals(3, UserRepository.BEAN.get().count(UserCriteria()))
        assertNotNull(UserRepository.BEAN.get().fetchById(DBReset.ADMIN_ID))
    }

    @Test
    fun wrongPassword_isRefusedAsWrongCredentials() {
        assertEquals(SessionStructs.Error.INVALID_CREDENTIALS, refusal("admin", "wrong-password"))
    }

    @Test
    fun unknownUser_isRefusedAsWrongCredentials() {
        assertEquals(SessionStructs.Error.INVALID_CREDENTIALS, refusal("ninguem", "ninguem"))
    }
}
