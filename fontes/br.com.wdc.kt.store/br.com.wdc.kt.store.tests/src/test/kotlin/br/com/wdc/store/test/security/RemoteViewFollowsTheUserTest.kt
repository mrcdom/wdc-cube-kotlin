package br.com.wdc.store.test.security

import br.com.wdc.framework.commons.concurrent.ThreadScheduledExecutor
import br.com.wdc.framework.api.security.PasswordVerifiers
import br.com.wdc.framework.cube.remote.javalin.DispatcherController
import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.store.domain.StoreConfig
import br.com.wdc.store.domain.StoreTransactions
import br.com.wdc.framework.domain.security.AuthenticationService
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.domain.user.UserCriteria
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER_SESSION
import br.com.wdc.framework.auth.AuthenticationServiceImpl
import br.com.wdc.store.presentation.presenter.open.login.LoginScope
import br.com.wdc.store.presentation.presenter.restricted.home.HomeScope
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.REMOTE_APPS
import br.com.wdc.store.test.util.REMOTE_HOSTING
import br.com.wdc.store.test.util.RemoteChannelClient
import br.com.wdc.store.test.util.RemoteChannelClient.Companion.BROWSER
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestEnvironmentExtension
import br.com.wdc.store.view.remote.RemoteStoreApplication
import br.com.wdc.store.view.remote.RemoteUserSessions
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.javalin.Javalin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
 * the password, the roles or the login changed through the repository, or the user was deleted — the page is signed out too:
 * its application forgets the user and shows the login, saying the session expired, and the browser gets it at once.
 * Another user's page goes on.
 *
 * The host is as the backend sets it up: the remote views' socket, the registry's flush, and the remote views
 * following the authentication service ([RemoteUserSessions]).
 */
class RemoteViewFollowsTheUserTest {

    companion object {
        private val limitBefore = StoreConfig.authRequestsPerMinute

        init {
            // without the per-address limit: the remote view's sign-ins count against its client's address, and the
            // suites of one run all sign in from this machine's
            StoreConfig.Internals.setAuthRequestsPerMinute(0)
        }

        private val env = RestTestEnvironment("wedocode-store-remote-follows-user")

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        private const val SESSION_EXPIRED = 9

        private lateinit var host: Javalin
        private var following: AutoCloseable? = null

        /** The registry's background work, while the host serves. */
        private val SCHEDULER = ThreadScheduledExecutor.ofVirtualThreads("test-registry")
        private var registryWork: AutoCloseable? = null

        @JvmStatic
        @BeforeAll
        fun startHost() {
            host = Javalin.create { config -> DispatcherController.configure(config, REMOTE_APPS) }.start("127.0.0.1", 0)
            registryWork = REMOTE_APPS.start(SCHEDULER)
            following = RemoteUserSessions(REMOTE_HOSTING).follow(AuthenticationService.BEAN.get() as AuthenticationServiceImpl)
        }

        @JvmStatic
        @AfterAll
        fun stopHost() {
            StoreConfig.Internals.setAuthRequestsPerMinute(limitBefore)
            following?.close()
            registryWork?.close()
            host.stop()
        }
    }

    /** A browser tab on a remote view, and the application the host keeps for it. */
    private class Page(val client: RemoteChannelClient) {
        var requestId = 0L
        val app: RemoteStoreApplication get() = REMOTE_APPS.get(client.sessionId) as RemoteStoreApplication
    }

    private val pages = ArrayList<Page>()

    @AfterEach
    fun closePages() {
        env.logout()
        for (page in pages) {
            page.client.close()
            REMOTE_APPS.get(page.client.sessionId)?.release()
        }
    }

    /** Opens a remote view and signs [userName] in on it, as its user would: the password typed, ciphered on the way. */
    private fun pageOf(userName: String, password: String = userName): Page {
        val page = Page(RemoteChannelClient(host.port())).also { pages += it }
        page.client.hello()
        page.client.send("""{"requestId":${page.requestId++},"event":["$BROWSER:-1"],"$BROWSER":{"p.path":""}}""")
        val login = page.client.awaitView(LoginScope.CLASS_ID) ?: fail("the login never came")
        signIn(
            page = page,
            login = login,
            userName = userName,
            password = password,
        )
        page.client.awaitView(HomeScope.CLASS_ID) ?: fail("the home never came")
        assertNotNull(page.app.subject, "$userName is signed in")
        return page
    }

    private fun signIn(page: Page, login: String, userName: String, password: String) {
        val client = page.client
        client.send(
            """{"requestId":${page.requestId++},"event":["$login:1"],"$login":{"p.userName":"$userName","p.password":"${client.cipher(password)}"}}""",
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
                val id = fields["#"]?.asString ?: continue
                if (id.startsWith(LoginScope.CLASS_ID + ":") && fields["error"]?.asJsonObject?.get("code")?.asInt == SESSION_EXPIRED) return id
            }
        }
        fail("the browser never got the login with the notice that the session expired")
    }

    /** @return the id of the login's view the browser got */
    private fun assertSignedOut(page: Page): String {
        val login = awaitExpiredLogin(page)
        assertNull(page.app.subject, "the application forgot the user")
        val shown = page.app.rootScope.content
        assertTrue(shown is LoginScope, "the application shows the login, not ${shown?.let { it::class.simpleName }}")
        assertEquals(SESSION_EXPIRED, shown.error?.code)
        assertTrue(page.client.views.none { it.startsWith(HomeScope.CLASS_ID + ":") }, "the browser was told to drop the home")
        return login
    }

    /** Still signed in, after whatever was to sign others out had the time to. */
    private fun assertStillSignedIn(page: Page, userId: Long) {
        // whatever was asked of the application has run: its actions run one after the other
        runBlocking { withTimeout(10_000) { page.app.launchNavigation { }.join() } }
        assertEquals(userId, page.app.subject?.id)
        assertTrue(page.app.rootScope.content is HomeScope)
        assertTrue(page.client.views.any { it.startsWith(HomeScope.CLASS_ID + ":") })
    }

    /** A change of a user, through the server's repository. */
    private fun updateUser(entity: User, projection: User) {
        val updated = runBlocking { env.userRepo.update(entity, null, projection) }
        assertTrue(updated)
    }

    @Test
    fun changingThePassword_signsOutTheUsersRemoteView_andOnlyTheirs() {
        val jdoe = pageOf("jdoe")
        val jroe = pageOf("jroe")

        updateUser(
            entity = User().apply { id = DBReset.JOHN_DOE_ID; password = PasswordVerifiers.fromPassword("n3w-password") },
            projection = User().apply { password = ProjectionValues.str },
        )

        val login = assertSignedOut(jdoe)
        assertStillSignedIn(
            page = jroe,
            userId = DBReset.JANE_ROE_ID,
        )

        // the page works on: the user signs in again on it, with the new password
        signIn(
            page = jdoe,
            login = login,
            userName = "jdoe",
            password = "n3w-password",
        )
        jdoe.client.awaitView(HomeScope.CLASS_ID) ?: fail("the home never came back")
        assertEquals(DBReset.JOHN_DOE_ID, jdoe.app.subject?.id)
    }

    @Test
    fun changingTheRoles_signsOutTheUsersRemoteView() {
        val jdoe = pageOf("jdoe")
        val admin = pageOf("admin")

        updateUser(
            entity = User().apply { id = DBReset.JOHN_DOE_ID; roles = "CUSTOMER,MANAGER" },
            projection = User().apply { roles = ProjectionValues.str },
        )

        assertSignedOut(jdoe)
        assertStillSignedIn(
            page = admin,
            userId = DBReset.ADMIN_ID,
        )
    }

    @Test
    fun aChangeSignsNoOneOut_beforeItCommits_norWhenItIsRolledBack() {
        val jdoe = pageOf("jdoe")
        val transactions = StoreTransactions.BEAN.get()
        val newRoles = User().apply { id = DBReset.JOHN_DOE_ID; roles = "CUSTOMER,MANAGER" }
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
            page = jdoe,
            userId = DBReset.JOHN_DOE_ID,
        )

        // committed: only then is the page signed out
        runBlocking {
            transactions.required {
                env.userRepo.update(newRoles, null, rolesOnly)
                assertStillSignedIn(
                    page = jdoe,
                    userId = DBReset.JOHN_DOE_ID,
                )
            }
        }
        assertSignedOut(jdoe)
    }

    @Test
    fun changingTheLogin_signsOutTheUsersRemoteView() {
        val jroe = pageOf("jroe")

        updateUser(
            entity = User().apply { id = DBReset.JANE_ROE_ID; userName = "jane" },
            projection = User().apply { userName = ProjectionValues.str },
        )

        assertSignedOut(jroe)
    }

    @Test
    fun deletingTheUser_signsOutTheirRemoteView() {
        val temp = User().apply { userName = "temp"; password = PasswordVerifiers.fromPassword("t3mp"); name = "Temp"; roles = "CUSTOMER" }
        runBlocking { assertTrue(env.userRepo.insert(temp)) }
        val page = pageOf(
            userName = "temp",
            password = "t3mp",
        )

        runBlocking { assertEquals(1, env.userRepo.delete(UserCriteria().withUserId(temp.id))) }

        assertSignedOut(page)
    }

    @Test
    fun aChangeOfWhatNoSessionDecidesWith_signsNoOneOut() {
        val jdoe = pageOf("jdoe")

        updateUser(
            entity = User().apply { id = DBReset.JOHN_DOE_ID; name = "John Q. Doe" },
            projection = User().apply { name = ProjectionValues.str },
        )
        // and a change that does sign someone else out went all the way: what was to reach this page has reached it
        val jroe = pageOf("jroe")
        updateUser(
            entity = User().apply { id = DBReset.JANE_ROE_ID; roles = "MANAGER" },
            projection = User().apply { roles = ProjectionValues.str },
        )
        assertSignedOut(jroe)

        assertStillSignedIn(
            page = jdoe,
            userId = DBReset.JOHN_DOE_ID,
        )
    }

    @Test
    fun aPageWhoseBrowserWentAway_isSignedOutToo_andShowsTheLoginWhenItComesBack() {
        val jdoe = pageOf("jdoe")
        val app = jdoe.app
        // the socket drops; a signed-in user's session waits for the browser to come back
        jdoe.client.close()
        runBlocking { withTimeout(10_000) { while (app.remote.wsSession != null) delay(20) } }

        updateUser(
            entity = User().apply { id = DBReset.JOHN_DOE_ID; roles = "MANAGER" },
            projection = User().apply { roles = ProjectionValues.str },
        )
        runBlocking { withTimeout(10_000) { while (app.subject != null) delay(20) } }

        // the same session, from a new socket: it gets every view again, and they are the login's
        val socket = RemoteChannelClient(
            port = host.port(),
            sessionId = jdoe.client.sessionId,
        )
        val back = Page(socket).also { pages += it }
        back.client.hello(lastSeen = 1)
        assertNotNull(back.client.awaitView(LoginScope.CLASS_ID), "the browser that comes back gets the login")
        assertTrue(back.client.views.none { it.startsWith(HomeScope.CLASS_ID + ":") })
    }

    // :: The session of the API a remote sign-in makes

    private fun sessionsOf(userId: Long): Int =
        StoreDSLContext.BEAN.get().fetchCount(EN_USER_SESSION, EN_USER_SESSION.USERID.eq(userId))

    @Test
    fun aRemoteSignIn_holdsASessionOfTheApi_likeAnyClient_andSigningOutEndsIt() {
        // the page's actions run here, for the user its access token names: the sign-in opened a session for them
        val jdoe = pageOf("jdoe")

        assertEquals(DBReset.JOHN_DOE_ID, jdoe.app.subject?.id)
        assertTrue(jdoe.app.session.isOpen)
        assertEquals(1, sessionsOf(DBReset.JOHN_DOE_ID), "one session stored")

        runBlocking { jdoe.app.endSession() }
        assertEquals(0, sessionsOf(DBReset.JOHN_DOE_ID), "ended on the server")
    }
}
