package br.com.wdc.store.test

import br.com.wdc.store.domain.user.UserRepository
import br.com.wdc.store.domain.user.UserCriteria
import br.com.wdc.framework.api.server.LocalActionRunner
import br.com.wdc.store.api.impl.StoreApiImpls
import br.com.wdc.store.presentation.presenter.StoreSession
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.TestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlinx.coroutines.runBlocking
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
        StoreSession { LocalActionRunner(StoreApiImpls.invoker, throughCodecs = true) { null } }
            .signIn(userName, password)?.user
    }

    @Test
    fun admin_logsIn() {
        val subject = login("admin")
        assertEquals(DBReset.ADMIN_ID, subject!!.id)
        assertEquals("John Smith", subject.name)
    }

    @Test
    fun customer_logsIn() {
        val subject = login("fulano")
        assertEquals(DBReset.FULANO_ID, subject!!.id)
        assertEquals("John Doe", subject.name)
    }

    @Test
    fun customerWhoseDigestHasTheSignBit_logsIn() {
        val subject = login("beotrano")
        assertEquals(DBReset.BEOTRANO_ID, subject!!.id)
    }

    @Test
    fun repositoriesInsideTheServer_areNotRestricted_theApiIs() = runBlocking {
        // Inside the server, the caller of the repository is the presentation, and it is the one that asks only for
        // what belongs to the user. Access control lives at the HTTP boundary (see the SecuredRest* tests).
        login("fulano")
        assertEquals(3, UserRepository.BEAN.get().count(UserCriteria()))
        assertNotNull(UserRepository.BEAN.get().fetchById(DBReset.ADMIN_ID))
    }

    @Test
    fun wrongPassword_isRefused() {
        assertNull(login("admin", "wrong-password"))
    }

    @Test
    fun unknownUser_isRefused() {
        assertNull(login("ninguem", "ninguem"))
    }
}
