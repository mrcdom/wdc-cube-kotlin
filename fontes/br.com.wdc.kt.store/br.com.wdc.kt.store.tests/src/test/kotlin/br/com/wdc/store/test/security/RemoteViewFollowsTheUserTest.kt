package br.com.wdc.store.test.security

import kotlin.test.assertFailsWith
import br.com.wdc.store.persistence.client.RestTransactionService
import br.com.wdc.framework.cube.remote.javalin.DispatcherController
import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.store.domain.security.AuthenticationService
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.domain.user.UserCriteria
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.persistence.client.OkHttpTransport
import br.com.wdc.store.persistence.client.RestAuthenticationService
import br.com.wdc.store.persistence.client.RestConfig
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER_SESSION
import br.com.wdc.store.persistence.security.AuthenticationServiceImpl
import br.com.wdc.store.presentation.presenter.open.login.LoginScope
import br.com.wdc.store.presentation.presenter.open.login.calls.CredentialsCheck
import br.com.wdc.store.presentation.presenter.restricted.home.HomeScope
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.RemoteChannelClient
import br.com.wdc.store.test.util.RemoteChannelClient.Companion.BROWSER
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import br.com.wdc.store.view.remote.RemoteRootPresenter
import br.com.wdc.store.view.remote.RemoteUserSessions
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.javalin.Javalin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.extension.RegisterExtension

/**
 * A remote view is signed in as its user on the server, with no token to refuse. When the user's sessions are ended —
 * the password, the roles or the login changed through the API, or the user was deleted — the page is signed out too:
 * its application forgets the user and shows the login, saying the session expired, and the browser gets it at once.
 * Another user's page goes on.
 *
 * The host is as the backend sets it up: the remote views' socket, the registry's flush, and the remote views
 * following the authentication service ([RemoteUserSessions]).
 */
class RemoteViewFollowsTheUserTest {

    companion object {
        private val env = RestTestEnvironment("wedocode-store-remote-follows-user", jwtSecret = "remote-follows-user-secret-0123456789")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        private const val SESSION_EXPIRED = 7

        private lateinit var host: Javalin
        private var following: AutoCloseable? = null

        @JvmStatic
        @BeforeAll
        fun startHost() {
            host = Javalin.create { config -> DispatcherController.configure(config, RemoteRootPresenter.REGISTRY) }.start("127.0.0.1", 0)
            RemoteRootPresenter.REGISTRY.startFlushing()
            following = RemoteUserSessions().follow(AuthenticationService.BEAN.get() as AuthenticationServiceImpl)
        }

        @JvmStatic
        @AfterAll
        fun stopHost() {
            following?.close()
            RemoteRootPresenter.REGISTRY.stopFlushing()
            host.stop()
        }
    }

    /** A browser tab on a remote view, and the application the host keeps for it. */
    private class Page(val client: RemoteChannelClient) {
        var requestId = 0L
        val app: RemoteRootPresenter get() = RemoteRootPresenter.REGISTRY.get(client.sessionId) as RemoteRootPresenter
    }

    private val pages = ArrayList<Page>()

    @AfterEach
    fun closePages() {
        env.logout()
        for (page in pages) {
            page.client.close()
            RemoteRootPresenter.REGISTRY.get(page.client.sessionId)?.release()
        }
    }

    /** Opens a remote view and signs [userName] in on it, as its user would: the password typed, ciphered on the way. */
    private fun pageOf(userName: String, password: String = userName): Page {
        val page = Page(RemoteChannelClient(host.port())).also { pages += it }
        page.client.hello()
        page.client.send("""{"requestId":${page.requestId++},"event":["$BROWSER:-1"],"$BROWSER":{"p.path":""}}""")
        val login = page.client.awaitView(LoginScope.VID) ?: fail("the login never came")
        signIn(
            page = page,
            login = login,
            userName = userName,
            password = password,
        )
        page.client.awaitView(HomeScope.VID) ?: fail("the home never came")
        assertNotNull(page.app.subject, "$userName is signed in")
        return page
    }

    private fun signIn(page: Page, login: String, userName: String, password: String) {
        val client = page.client
        client.send(
            """{"requestId":${page.requestId++},"event":["$login:1"],"$login":{"userName":"$userName","password":"${client.cipher(password)}"}}""",
        )
    }

    /**
     * The login the host sends [page] on its own, telling the session expired: its view's id. Fails when it does not
     * come in a few seconds — the browser would go on showing what the user may no longer see.
     */
    private fun awaitExpiredLogin(page: Page): String {
        val until = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < until) {
            val message = page.client.next(1) ?: continue
            val scopes = (JsonParser.parseString(message) as? JsonObject)?.getAsJsonArray("scopes") ?: continue
            for (scope in scopes) {
                val fields = scope.asJsonObject
                val id = fields["id"]?.asString ?: continue
                if (id.startsWith(LoginScope.VID + ":") && fields["errorCode"]?.asInt == SESSION_EXPIRED) return id
            }
        }
        fail("the browser never got the login with the notice that the session expired")
    }

    /** @return the id of the login's view the browser got */
    private fun assertSignedOut(page: Page): String {
        val login = awaitExpiredLogin(page)
        assertNull(page.app.subject, "the application forgot the user")
        val shown = page.app.scope.content
        assertTrue(shown is LoginScope, "the application shows the login, not ${shown?.let { it::class.simpleName }}")
        assertEquals(SESSION_EXPIRED, shown.errorCode)
        assertTrue(page.client.views.none { it.startsWith(HomeScope.VID + ":") }, "the browser was told to drop the home")
        return login
    }

    /** Still signed in, after whatever was to sign others out had the time to. */
    private fun assertStillSignedIn(page: Page, userId: Long) {
        // whatever was asked of the application has run: its actions run one after the other
        runBlocking { withTimeout(10_000) { page.app.launchNavigation { }.join() } }
        assertEquals(userId, page.app.subject?.id)
        assertTrue(page.app.scope.content is HomeScope)
        assertTrue(page.client.views.any { it.startsWith(HomeScope.VID + ":") })
    }

    /** A change of a user through the API, by the admin signed in to it. */
    private fun updateUser(entity: User, projection: User) {
        val updated = runBlocking { env.userRepo.update(entity, null, projection) }
        assertTrue(updated)
    }

    @Test
    fun changingThePassword_throughTheApi_signsOutTheUsersRemoteView_andOnlyTheirs() {
        val fulano = pageOf("fulano")
        val beotrano = pageOf("beotrano")

        env.loginAs("admin")
        updateUser(
            entity = User().apply { id = DBReset.FULANO_ID; password = env.authClient!!.encryptPassword("n3w-password") },
            projection = User().apply { password = ProjectionValues.str },
        )

        val login = assertSignedOut(fulano)
        assertStillSignedIn(
            page = beotrano,
            userId = DBReset.BEOTRANO_ID,
        )

        // the page works on: the user signs in again on it, with the new password
        signIn(
            page = fulano,
            login = login,
            userName = "fulano",
            password = "n3w-password",
        )
        fulano.client.awaitView(HomeScope.VID) ?: fail("the home never came back")
        assertEquals(DBReset.FULANO_ID, fulano.app.subject?.id)
    }

    @Test
    fun changingTheRoles_throughTheApi_signsOutTheUsersRemoteView() {
        val fulano = pageOf("fulano")
        val admin = pageOf("admin")

        env.loginAs("admin")
        updateUser(
            entity = User().apply { id = DBReset.FULANO_ID; roles = "CUSTOMER,MANAGER" },
            projection = User().apply { roles = ProjectionValues.str },
        )

        assertSignedOut(fulano)
        assertStillSignedIn(
            page = admin,
            userId = DBReset.ADMIN_ID,
        )
    }

    @Test
    fun aChangeSignsNoOneOut_beforeItCommits_norWhenItIsRolledBack() {
        val fulano = pageOf("fulano")
        env.loginAs("admin")
        val transactions = RestTransactionService(env.transport)
        val newRoles = User().apply { id = DBReset.FULANO_ID; roles = "CUSTOMER,MANAGER" }
        val rolesOnly = User().apply { roles = ProjectionValues.str }

        // rolled back: the user is what they were, and their page stays
        assertFailsWith<IllegalStateException> {
            runBlocking {
                transactions.required {
                    env.userRepo.update(newRoles, null, rolesOnly)
                    throw IllegalStateException("changed my mind")
                }
            }
        }
        assertStillSignedIn(
            page = fulano,
            userId = DBReset.FULANO_ID,
        )

        // committed by another request than the one that changed the user: only then is the page signed out
        runBlocking {
            transactions.required {
                env.userRepo.update(newRoles, null, rolesOnly)
                assertStillSignedIn(
                    page = fulano,
                    userId = DBReset.FULANO_ID,
                )
            }
        }
        assertSignedOut(fulano)
    }

    @Test
    fun changingTheLogin_throughTheApi_signsOutTheUsersRemoteView() {
        val beotrano = pageOf("beotrano")

        env.loginAs("admin")
        updateUser(
            entity = User().apply { id = DBReset.BEOTRANO_ID; userName = "jane" },
            projection = User().apply { userName = ProjectionValues.str },
        )

        assertSignedOut(beotrano)
    }

    @Test
    fun deletingTheUser_throughTheApi_signsOutTheirRemoteView() {
        env.loginAs("admin")
        val temp = User().apply { userName = "temp"; password = env.authClient!!.encryptPassword("t3mp"); name = "Temp"; roles = "CUSTOMER" }
        runBlocking { assertTrue(env.userRepo.insert(temp)) }
        val page = pageOf(
            userName = "temp",
            password = "t3mp",
        )

        env.loginAs("admin")
        runBlocking { assertEquals(1, env.userRepo.delete(UserCriteria().withUserId(temp.id))) }

        assertSignedOut(page)
    }

    @Test
    fun aChangeOfWhatNoSessionDecidesWith_signsNoOneOut() {
        val fulano = pageOf("fulano")

        env.loginAs("admin")
        updateUser(
            entity = User().apply { id = DBReset.FULANO_ID; name = "John Q. Doe" },
            projection = User().apply { name = ProjectionValues.str },
        )
        // and a change that does sign someone else out went all the way: what was to reach this page has reached it
        val beotrano = pageOf("beotrano")
        updateUser(
            entity = User().apply { id = DBReset.BEOTRANO_ID; roles = "MANAGER" },
            projection = User().apply { roles = ProjectionValues.str },
        )
        assertSignedOut(beotrano)

        assertStillSignedIn(
            page = fulano,
            userId = DBReset.FULANO_ID,
        )
    }

    @Test
    fun aPageWhoseBrowserWentAway_isSignedOutToo_andShowsTheLoginWhenItComesBack() {
        val fulano = pageOf("fulano")
        val app = fulano.app
        // the socket drops; a signed-in user's session waits for the browser to come back
        fulano.client.close()
        runBlocking { withTimeout(10_000) { while (app.remote.wsSession != null) delay(20) } }

        env.loginAs("admin")
        updateUser(
            entity = User().apply { id = DBReset.FULANO_ID; roles = "MANAGER" },
            projection = User().apply { roles = ProjectionValues.str },
        )
        runBlocking { withTimeout(10_000) { while (app.subject != null) delay(20) } }

        // the same session, from a new socket: it gets every view again, and they are the login's
        val socket = RemoteChannelClient(
            port = host.port(),
            sessionId = fulano.client.sessionId,
        )
        val back = Page(socket).also { pages += it }
        back.client.hello(lastSeen = 1)
        assertNotNull(back.client.awaitView(LoginScope.VID), "the browser that comes back gets the login")
        assertTrue(back.client.views.none { it.startsWith(HomeScope.VID + ":") })
    }

    // :: The session of the API a remote sign-in makes

    private fun sessionsOf(userId: Long): Int =
        StoreDSLContext.BEAN.get().fetchCount(EN_USER_SESSION, EN_USER_SESSION.USERID.eq(userId))

    @Test
    fun aRemoteSignIn_leavesNoSessionOfTheApiBehind() {
        // the sign-in proves the password through the authentication service, which makes a session; nothing on the
        // server ever sends its tokens, and it used to stay for as long as its refresh token lasted
        val auth = AuthenticationService.BEAN.get() as AuthenticationServiceImpl
        val heldBefore = auth.liveSessions

        val fulano = pageOf("fulano")

        assertEquals(0, sessionsOf(DBReset.FULANO_ID), "no session stored")
        assertEquals(heldBefore, auth.liveSessions, "none held in memory")
        assertEquals(DBReset.FULANO_ID, fulano.app.subject?.id, "and the page is signed in without it")
    }

    @Test
    fun aClientsSignIn_keepsItsSession() {
        // the same call in a client app: the service there holds the session, and every call that follows needs it
        val server = AuthenticationService.BEAN.get()
        val client = object : AuthenticationService by server {
            override val holdsSession: Boolean get() = true
        }
        AuthenticationService.BEAN.set(client)
        try {
            val subject = runBlocking {
                CredentialsCheck(
                    userName = "fulano",
                    password = "fulano",
                ).run()
            }
            assertEquals(DBReset.FULANO_ID, subject?.id)
            assertEquals(1, sessionsOf(DBReset.FULANO_ID))
        } finally {
            AuthenticationService.BEAN.set(server)
        }
        assertTrue(RestAuthenticationService(RestConfig(OkHttpTransport("http://127.0.0.1:${env.port}"))).holdsSession, "the client's service says it holds it")
    }
}
