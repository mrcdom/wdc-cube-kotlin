package br.com.wdc.store.test.security

import br.com.wdc.framework.api.security.PasswordVerifiers
import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.framework.domain.security.AuthenticationService
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.domain.user.UserCriteria
import br.com.wdc.framework.auth.AuthenticationServiceImpl
import br.com.wdc.store.persistence.security.PostgresSessionEvents
import br.com.wdc.framework.auth.SessionEvents
import br.com.wdc.store.presentation.presenter.open.login.LoginScope
import br.com.wdc.store.presentation.presenter.restricted.home.HomeScope
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.NeverScheduled
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TEST_SECURITY
import br.com.wdc.store.test.util.TestDatabase
import br.com.wdc.store.test.util.TestEnvironmentExtension
import br.com.wdc.store.view.remote.RemoteStoreApplication
import br.com.wdc.store.view.remote.RemoteUserSessions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.extension.RegisterExtension
import br.com.wdc.store.persistence.StoreRepositoryBootstrap.authSettings

/**
 * Two backend instances on the same database. Instance A answers the API, where a user is changed; instance B holds
 * the remote views — its own registry of remote applications, following its own authentication service. What ends a
 * user's sessions on A signs that user's remote view out on B, told by the notices between the instances; and when
 * the notices may have been missed, B checks the user of each of its remote views against the database.
 */
class RemoteViewOnAnotherInstanceTest {

    companion object {
        private const val SECRET = "remote-other-instance-secret-0123456789"

        private val env = RestTestEnvironment("wedocode-store-remote-other-instance", jwtSecret = SECRET)

        @JvmField
        @RegisterExtension
        val envExtension = TestEnvironmentExtension(env)

        private const val SESSION_EXPIRED = 9
    }

    /**
     * The notices between two instances, in memory: what one end tells, the other hears at once — unless the link is
     * down, when it is lost; a link that comes back tells both ends they may have missed something, as the mesh and
     * the database listener do.
     */
    private class Link {
        private var up = true

        inner class End : SessionEvents {
            lateinit var other: End
            private var onEnded: (String) -> Unit = {}
            private var onUserEnded: (Long) -> Unit = {}
            var onMissed: () -> Unit = {}
                private set

            override fun sessionEnded(sessionId: String) {
                if (up) other.onEnded(sessionId)
            }

            override fun userSessionsEnded(userId: Long) {
                if (up) other.onUserEnded(userId)
            }

            override fun listen(onEnded: (sessionId: String) -> Unit, onUserEnded: (userId: Long) -> Unit, onMissed: () -> Unit) {
                this.onEnded = onEnded
                this.onUserEnded = onUserEnded
                this.onMissed = onMissed
            }
        }

        val a = End()
        val b = End()

        init {
            a.other = b
            b.other = a
        }

        fun drop() {
            up = false
        }

        fun comeBack() {
            up = true
            a.onMissed()
            b.onMissed()
        }
    }

    private val environmentService: AuthenticationService = AuthenticationService.BEAN.get()
    private val hostingB = RemoteStoreApplication.hosting(TEST_SECURITY)
    private val registryB = hostingB.registry()
    private val closing = ArrayList<AutoCloseable>()

    /** Instance B's authentication service, once [twoInstances] made it. */
    private lateinit var instanceB: AuthenticationServiceImpl

    @AfterEach
    fun tearDown() {
        env.logout()
        AuthenticationService.BEAN.set(environmentService)
        registryB.applications().forEach { it.release() }
        closing.asReversed().forEach { it.close() }
    }

    /**
     * Makes the two instances, each with its end of the notices: A becomes the service the server's repository tells, and B's
     * remote views follow B.
     */
    private fun twoInstances(eventsA: SessionEvents, eventsB: SessionEvents) {
        val instanceA = AuthenticationServiceImpl(authSettings(SECRET, NeverScheduled).withEvents(eventsA))
        instanceB = AuthenticationServiceImpl(authSettings(SECRET, NeverScheduled).withEvents(eventsB))
        AuthenticationService.BEAN.set(instanceA)
        closing += RemoteUserSessions(hostingB).follow(instanceB)
    }

    /** A remote view on instance B, with [userName] signed in on it through B's authentication service. */
    private fun remoteViewOnB(userName: String, password: String = userName): RemoteStoreApplication {
        val instanceA = AuthenticationService.BEAN.get()
        AuthenticationService.BEAN.set(instanceB)
        try {
            val app = registryB.getOrCreate(TEST_SECURITY.newSessionId(), emptyMap()) as RemoteStoreApplication
            // a session goes where its client is with the first message after the handshake: here, with no client, at once
            runBlocking { app.remote.safeGo(null) }
            val login = app.rootScope.content as? LoginScope ?: fail("a new remote view shows the login")
            login.userName = userName
            runBlocking { login.onEnter(login.userName, password) }
            assertNotNull(app.subject, "$userName is signed in on B")
            val home = app.rootScope.content as? HomeScope ?: fail("$userName is on the Home")
            // the Home loads its products off the turn of the actions: a session ended before that load reached the
            // server would sign the view out for the load, not for what the test does next
            val loaded = runBlocking {
                withTimeoutOrNull(10_000) {
                    while (home.productsPanel?.products == null) delay(20)
                    true
                }
            }
            assertEquals(true, loaded, "the Home's products arrived")
            return app
        } finally {
            AuthenticationService.BEAN.set(instanceA)
        }
    }

    /** Waits for [app] to be signed out, for a few seconds; `false` when it never is. */
    private fun signedOutSoon(app: RemoteStoreApplication): Boolean = runBlocking {
        withTimeoutOrNull(10_000) {
            while (app.subject != null || app.rootScope.content !is LoginScope) delay(20)
            true
        } ?: false
    }

    private fun assertSignedOut(app: RemoteStoreApplication, why: String) {
        assertTrue(signedOutSoon(app), why)
        assertNull(app.subject)
        assertEquals(SESSION_EXPIRED, (app.rootScope.content as LoginScope).error?.code, "the login says the session expired")
    }

    private fun assertStillSignedIn(app: RemoteStoreApplication, userId: Long) {
        // whatever was asked of the application has run: its actions run one after the other
        runBlocking { app.launchNavigation { }.join() }
        assertEquals(userId, app.subject?.id)
        assertTrue(app.rootScope.content is HomeScope)
    }

    /** A change of a user on instance A, through its repository. */
    private fun updateUser(entity: User, projection: User) {
        val updated = runBlocking { env.userRepo.update(entity, null, projection) }
        assertTrue(updated)
    }

    private fun changeJdoesPassword() {
        updateUser(
            entity = User().apply { id = DBReset.JOHN_DOE_ID; password = PasswordVerifiers.fromPassword("n3w-password") },
            projection = User().apply { password = ProjectionValues.str },
        )
    }

    @Test
    fun aChangeOnOneInstance_signsOutTheUsersRemoteViewOnAnother_andOnlyTheirs() {
        val link = Link()
        twoInstances(
            eventsA = link.a,
            eventsB = link.b,
        )
        val jdoe = remoteViewOnB("jdoe")
        val jroe = remoteViewOnB("jroe")

        changeJdoesPassword()

        assertSignedOut(
            app = jdoe,
            why = "B was told that A ended jdoe's sessions",
        )
        assertStillSignedIn(
            app = jroe,
            userId = DBReset.JANE_ROE_ID,
        )
    }

    @Test
    fun withoutNoticesBetweenTheInstances_theRemoteViewOnAnotherStaysSignedIn() {
        // why the notice exists: with none, B never learns of it
        twoInstances(
            eventsA = SessionEvents.LOCAL,
            eventsB = SessionEvents.LOCAL,
        )
        val jdoe = remoteViewOnB("jdoe")

        changeJdoesPassword()

        assertStillSignedIn(
            app = jdoe,
            userId = DBReset.JOHN_DOE_ID,
        )
    }

    @Test
    fun afterMissedNotices_eachRemoteViewChecksItsUser_andTheOnesThatChangedAreSignedOut() {
        val link = Link()
        twoInstances(
            eventsA = link.a,
            eventsB = link.b,
        )
        val temp = User().apply { userName = "temp"; password = PasswordVerifiers.fromPassword("t3mp"); name = "Temp"; roles = "CUSTOMER" }
        runBlocking { assertTrue(env.userRepo.insert(temp)) }

        val newPassword = remoteViewOnB("jdoe")
        val newRoles = remoteViewOnB("jroe")
        val deleted = remoteViewOnB(
            userName = "temp",
            password = "t3mp",
        )
        val unchanged = remoteViewOnB("admin")

        // the instances cannot talk: what A ends meanwhile, nobody tells B
        link.drop()
        changeJdoesPassword()
        updateUser(
            entity = User().apply { id = DBReset.JANE_ROE_ID; roles = "MANAGER" },
            projection = User().apply { roles = ProjectionValues.str },
        )
        runBlocking { assertEquals(1, env.userRepo.delete(UserCriteria().withUserId(temp.id))) }
        // a change that ends no session, of the user who stays
        updateUser(
            entity = User().apply { id = DBReset.ADMIN_ID; name = "John Q. Smith" },
            projection = User().apply { name = ProjectionValues.str },
        )
        assertStillSignedIn(
            app = newPassword,
            userId = DBReset.JOHN_DOE_ID,
        )

        link.comeBack()

        assertSignedOut(
            app = newPassword,
            why = "the password was written meanwhile",
        )
        assertSignedOut(
            app = newRoles,
            why = "the roles changed meanwhile",
        )
        assertSignedOut(
            app = deleted,
            why = "the user is gone",
        )
        assertStillSignedIn(
            app = unchanged,
            userId = DBReset.ADMIN_ID,
        )
    }

    @Test
    fun onPostgreSQL_theDatabaseTellsTheOtherInstance() {
        assumeTrue(TestDatabase.postgres, "LISTEN/NOTIFY: PostgreSQL only")
        val eventsA = PostgresSessionEvents(env.dataSource).start().also { closing += it }
        val eventsB = PostgresSessionEvents(env.dataSource).start().also { closing += it }
        twoInstances(
            eventsA = eventsA,
            eventsB = eventsB,
        )
        Thread.sleep(500) // B's listener is on
        val jdoe = remoteViewOnB("jdoe")
        val jroe = remoteViewOnB("jroe")

        changeJdoesPassword()

        assertSignedOut(
            app = jdoe,
            why = "B heard on the database that A ended jdoe's sessions",
        )
        assertStillSignedIn(
            app = jroe,
            userId = DBReset.JANE_ROE_ID,
        )
    }
}
