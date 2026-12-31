package br.com.wdc.store.test.security

import br.com.wdc.framework.api.Api
import br.com.wdc.framework.api.ApiException
import br.com.wdc.framework.api.security.PasswordVerifiers
import br.com.wdc.framework.api.server.LocalActionRunner
import br.com.wdc.framework.domain.projection.PV
import br.com.wdc.store.api.impl.StoreApiImpls
import br.com.wdc.framework.domain.security.AuthenticationService
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.domain.user.UserCriteria
import br.com.wdc.store.domain.user.UserRepository
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER
import br.com.wdc.framework.api.session.SessionStructs.SessionUser
import br.com.wdc.framework.api.session.UserSession
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * A session decides with what the user is now: a renewal carries the user's current roles and login, a change of
 * either ends the user's sessions, and a deleted user's sessions end with it. A new password ends them too: whoever
 * signed in with the old one does not stay in. The repository does it ([UserRepository]), whoever writes the user.
 */
class SessionFollowsTheUserTest {

    companion object {
        private val env = RestTestEnvironment("wedocode-store-session-follows-user")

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
        val client = env.session!!
        return client.accessToken!! to client.refreshToken!!
    }

    private fun rolesOf(accessToken: String): Set<String>? = server.resolveToken(accessToken)?.roles

    @Test
    fun aRenewal_carriesTheRolesTheUserHasNow() = runBlocking {
        val (access, refresh) = sessionOf("jdoe")
        assertEquals(setOf("CUSTOMER"), rolesOf(access))

        // changed behind the repository's back: the session is not ended, but its renewal reads the user again
        StoreDSLContext.BEAN.get().update(EN_USER).set(EN_USER.ROLES, "MANAGER").where(EN_USER.ID.eq(DBReset.JOHN_DOE_ID)).execute()

        val renewed = assertNotNull(server.refresh(refresh))
        assertEquals(setOf("MANAGER"), rolesOf(renewed.accessToken))
    }

    /** The client learns them too: a renewal brings the roles the screens offer by ([UserSession.roles]), and hands its user on. */
    @Test
    fun theClientsSession_takesTheRolesOfTheRenewal() = runBlocking {
        val session = UserSession { LocalActionRunner(StoreApiImpls.REGISTRY.get()!!.invoker(), throughCodecs = true) }
        assertNotNull(session.signIn(userName = "jdoe", password = "jdoe"))
        assertEquals(setOf("CUSTOMER"), session.roles)

        StoreDSLContext.BEAN.get().update(EN_USER).set(EN_USER.ROLES, "MANAGER").where(EN_USER.ID.eq(DBReset.JOHN_DOE_ID)).execute()

        var renewedFor: SessionUser? = null
        session.onRenewed = { renewedFor = it }

        assertTrue(session.renew(session.accessToken!!))
        assertEquals(setOf("MANAGER"), session.roles)
        assertEquals(listOf("MANAGER"), renewedFor?.roles, "the application is handed the user the renewal answered")
        session.signOut()
        assertEquals(emptySet<String>(), session.roles)
    }

    @Test
    fun changingTheRolesOrTheLogin_endsTheUsersSessions() = runBlocking {
        val (jdoeAccess, jdoeRefresh) = sessionOf("jdoe")
        val (jroeAccess, _) = sessionOf("jroe")

        // a change of the name only: what the sessions decide with is the same, they go on
        val renamed = env.userRepo.update(
            User().apply { id = DBReset.JOHN_DOE_ID; name = "John Q. Doe" },
            null,
            User().apply { name = PV.str },
        )
        assertTrue(renamed)
        assertNotNull(rolesOf(jdoeAccess), "the name is not what a session decides with")

        val promoted = env.userRepo.update(
            User().apply { id = DBReset.JOHN_DOE_ID; roles = "CUSTOMER,MANAGER" },
            null,
            User().apply { roles = PV.str },
        )
        assertTrue(promoted)
        assertNull(rolesOf(jdoeAccess), "the access token no longer resolves")
        assertNull(server.refresh(jdoeRefresh), "and the refresh token renews nothing")
        assertEquals(setOf("CUSTOMER", "MANAGER"), rolesOf(sessionOf("jdoe").first), "a new sign-in carries the new roles")
        assertNotNull(rolesOf(jroeAccess), "another user's session goes on")

        val (beforeRename, _) = sessionOf("jroe")
        val loginChanged = env.userRepo.update(
            User().apply { id = DBReset.JANE_ROE_ID; userName = "jane" },
            null,
            User().apply { userName = PV.str },
        )
        assertTrue(loginChanged)
        assertNull(rolesOf(beforeRename), "a new login ends the sessions too")
    }

    @Test
    fun changingThePassword_endsTheUsersSessions_andOnlyTheirs() {
        runBlocking {
            val (jdoeAccess, jdoeRefresh) = sessionOf("jdoe")
            val (jroeAccess, _) = sessionOf("jroe")

            val (adminAccess, _) = sessionOf("admin")
            val changed = env.userRepo.update(
                User().apply { id = DBReset.JOHN_DOE_ID; password = PasswordVerifiers.fromPassword("n3w-password") },
                null,
                User().apply { password = PV.str },
            )
            assertTrue(changed)

            assertNull(rolesOf(jdoeAccess), "the session made with the old password no longer resolves")
            assertNull(server.refresh(jdoeRefresh), "and its refresh token renews nothing")
            assertNotNull(rolesOf(jroeAccess), "another user's session goes on")
            assertNotNull(rolesOf(adminAccess), "and so does an admin's")

            assertEquals(Api.Error.SESSION_EXPIRED, assertFailsWith<ApiException> { env.loginAs("jdoe", "jdoe") }.error)
            assertNotNull(rolesOf(sessionOf("jdoe", "n3w-password").first), "the user signs in again, with the new password")
        }
    }

    @Test
    fun anUpdateThatCarriesNoPassword_endsNoSession_evenWhenItProjectsOne() {
        runBlocking {
            val (jdoeAccess, _) = sessionOf("jdoe")

            // the password marked but not given is left as it is (the repository never clears it): nothing changed
            val renamed = env.userRepo.update(
                User().apply { id = DBReset.JOHN_DOE_ID; name = "John Q. Doe" },
                null,
                User().apply { name = PV.str; password = PV.str },
            )
            assertTrue(renamed)

            assertNotNull(rolesOf(jdoeAccess))
        }
    }

    @Test
    fun anAdminWhoChangesTheirOwnPassword_isSignedOutToo() {
        runBlocking {
            val (ownAccess, _) = sessionOf("admin")
            val changed = env.userRepo.update(
                User().apply { id = DBReset.ADMIN_ID; password = PasswordVerifiers.fromPassword("n3w-admin") },
                null,
                User().apply { password = PV.str },
            )
            assertTrue(changed, "the request under way is answered")

            assertNull(rolesOf(ownAccess), "every session of the user ends, the one that asked included")
            assertNotNull(rolesOf(sessionOf("admin", "n3w-admin").first))
        }
    }

    @Test
    fun deletingAUserWithASession_endsIt() = runBlocking {
        val temp = User().apply { userName = "temp"; password = PasswordVerifiers.fromPassword("t3mp"); name = "Temp"; roles = "CUSTOMER" }
        assertTrue(env.userRepo.insert(temp))
        val (access, refresh) = sessionOf("temp", "t3mp")

        // the session refers to the user's row: the delete used to fail on it
        assertEquals(1, env.userRepo.delete(UserCriteria().withUserId(temp.id)))
        assertNull(rolesOf(access))
        assertNull(server.refresh(refresh))
    }
}
