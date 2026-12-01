package br.com.wdc.store.test.security

import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.store.domain.security.AuthenticationService
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.domain.user.UserCriteria
import br.com.wdc.store.domain.user.UserRepository
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * A session decides with what the user is now: a renewal carries the user's current roles and login, a change of
 * either ends the user's sessions, and a deleted user's sessions end with it.
 */
class SessionFollowsTheUserTest {

    companion object {
        private val env = RestTestEnvironment("wedocode-store-session-follows-user", jwtSecret = "session-follows-user-secret-0123456789")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)
    }

    private val server: AuthenticationService get() = AuthenticationService.BEAN.get()

    @AfterEach
    fun signOut() = env.logout()

    /** The tokens of a session of [userName]'s, signed in through the API. */
    private fun sessionOf(userName: String, password: String = userName): Pair<String, String> {
        env.loginAs(userName, password)
        val client = env.authClient!!
        return client.accessToken!! to client.refreshToken!!
    }

    private fun rolesOf(accessToken: String): Set<String>? = server.resolveToken(accessToken)?.roles

    @Test
    fun aRenewal_carriesTheRolesTheUserHasNow() = runBlocking {
        val (access, refresh) = sessionOf("fulano")
        assertEquals(setOf("CUSTOMER"), rolesOf(access))

        // changed behind the API's back: the session is not ended, but its renewal reads the user again
        StoreDSLContext.BEAN.get().update(EN_USER).set(EN_USER.ROLES, "MANAGER").where(EN_USER.ID.eq(DBReset.FULANO_ID)).execute()

        val renewed = assertNotNull(server.refresh(refresh))
        assertEquals(setOf("MANAGER"), rolesOf(renewed.accessToken))
    }

    @Test
    fun aDeletedUser_renewsNothing() = runBlocking {
        env.loginAs("admin")
        val temp = User().apply { userName = "temp"; password = env.authClient!!.encryptPassword("t3mp"); name = "Temp"; roles = "CUSTOMER" }
        assertTrue(env.userRepo.insert(temp))
        val (_, refresh) = sessionOf("temp", "t3mp")

        // deleted on the server, not through the API: its sessions go with it, and no renewal brings one back
        assertEquals(1, UserRepository.BEAN.get().delete(UserCriteria().withUserId(temp.id)))
        assertNull(server.refresh(refresh))
    }

    @Test
    fun changingTheRolesOrTheLogin_throughTheApi_endsTheUsersSessions() = runBlocking {
        val (fulanoAccess, fulanoRefresh) = sessionOf("fulano")
        val (beotranoAccess, _) = sessionOf("beotrano")

        // a change of the name only: what the sessions decide with is the same, they go on
        env.loginAs("admin")
        val renamed = env.userRepo.update(
            User().apply { id = DBReset.FULANO_ID; name = "John Q. Doe" },
            null,
            User().apply { name = ProjectionValues.str },
        )
        assertTrue(renamed)
        assertNotNull(rolesOf(fulanoAccess), "the name is not what a session decides with")

        val promoted = env.userRepo.update(
            User().apply { id = DBReset.FULANO_ID; roles = "CUSTOMER,MANAGER" },
            null,
            User().apply { roles = ProjectionValues.str },
        )
        assertTrue(promoted)
        assertNull(rolesOf(fulanoAccess), "the access token no longer resolves")
        assertNull(server.refresh(fulanoRefresh), "and the refresh token renews nothing")
        assertEquals(setOf("CUSTOMER", "MANAGER"), rolesOf(sessionOf("fulano").first), "a new sign-in carries the new roles")
        assertNotNull(rolesOf(beotranoAccess), "another user's session goes on")

        val (beforeRename, _) = sessionOf("beotrano")
        env.loginAs("admin")
        val loginChanged = env.userRepo.update(
            User().apply { id = DBReset.BEOTRANO_ID; userName = "jane" },
            null,
            User().apply { userName = ProjectionValues.str },
        )
        assertTrue(loginChanged)
        assertNull(rolesOf(beforeRename), "a new login ends the sessions too")
    }

    @Test
    fun deletingAUserWithASession_throughTheApi_endsIt() = runBlocking {
        env.loginAs("admin")
        val temp = User().apply { userName = "temp"; password = env.authClient!!.encryptPassword("t3mp"); name = "Temp"; roles = "CUSTOMER" }
        assertTrue(env.userRepo.insert(temp))
        val (access, refresh) = sessionOf("temp", "t3mp")

        // the session refers to the user's row: the delete used to fail on it
        env.loginAs("admin")
        assertEquals(1, env.userRepo.delete(UserCriteria().withUserId(temp.id)))
        assertNull(rolesOf(access))
        assertNull(server.refresh(refresh))
    }
}
