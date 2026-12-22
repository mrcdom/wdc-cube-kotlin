package br.com.wdc.store.test.security

import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.framework.cube.remote.RemoteApplicationRegistry
import br.com.wdc.framework.domain.projection.ProjectionValues
import br.com.wdc.store.domain.security.AuthenticationService
import br.com.wdc.store.domain.user.User
import br.com.wdc.store.domain.user.UserCriteria
import br.com.wdc.store.persistence.security.AuthenticationServiceImpl
import br.com.wdc.store.persistence.security.PasswordVerifiers
import br.com.wdc.store.persistence.security.PostgresSessionEvents
import br.com.wdc.store.persistence.security.SessionEvents
import br.com.wdc.store.presentation.presenter.open.login.LoginScope
import br.com.wdc.store.presentation.presenter.restricted.home.HomeScope
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.test.util.RestTestEnvironment
import br.com.wdc.store.test.util.TestDatabase
import br.com.wdc.store.test.util.TestEnvironmentExtension
import br.com.wdc.store.view.remote.RemoteRootPresenter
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

        private const val SESSION_EXPIRED = 7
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
    private val registryB = RemoteApplicationRegistry(::RemoteRootPresenter)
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
        val instanceA = AuthenticationServiceImpl(
            jwtSecret = SECRET,
            sessionEvents = eventsA,
        )
        instanceB = AuthenticationServiceImpl(
            jwtSecret = SECRET,
            sessionEvents = eventsB,
        )
        AuthenticationService.BEAN.set(instanceA)
        closing += RemoteUserSessions(registryB).follow(instanceB)
    }

    /** A remote view on instance B, with [userName] signed in on it through B's authentication service. */
    private fun remoteViewOnB(userName: String, password: String = userName): RemoteRootPresenter {
        val instanceA = AuthenticationService.BEAN.get()
        AuthenticationService.BEAN.set(instanceB)
        try {
            val app = registryB.getOrCreate(RemoteAppSecurity.newSessionId(), emptyMap()) as RemoteRootPresenter
            // a session goes where its client is with the first message after the handshake: here, with no client, at once
            runBlocking { app.remote.safeGo(null) }
            val login = app.scope.content as? LoginScope ?: fail("a new remote view shows the login")
            login.userName = userName
            login.password = password
            runBlocking { login.onEnter() }
            assertNotNull(app.subject, "$userName is signed in on B")
            val home = app.scope.content as? HomeScope ?: fail("$userName is on the Home")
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
    private fun signedOutSoon(app: RemoteRootPresenter): Boolean = runBlocking {
        withTimeoutOrNull(10_000) {
            while (app.subject != null || app.scope.content !is LoginScope) delay(20)
            true
        } ?: false
    }

    private fun assertSignedOut(app: RemoteRootPresenter, why: String) {
        assertTrue(signedOutSoon(app), why)
        assertNull(app.subject)
        assertEquals(SESSION_EXPIRED, (app.scope.content as LoginScope).error?.code, "the login says the session expired")
    }

    private fun assertStillSignedIn(app: RemoteRootPresenter, userId: Long) {
        // whatever was asked of the application has run: its actions run one after the other
        runBlocking { app.launchNavigation { }.join() }
        assertEquals(userId, app.subject?.id)
        assertTrue(app.scope.content is HomeScope)
    }

    /** A change of a user on instance A, through its repository. */
    private fun updateUser(entity: User, projection: User) {
        val updated = runBlocking { env.userRepo.update(entity, null, projection) }
        assertTrue(updated)
    }

    private fun changeFulanosPassword() {
        updateUser(
            entity = User().apply { id = DBReset.FULANO_ID; password = PasswordVerifiers.fromPassword("n3w-password") },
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
        val fulano = remoteViewOnB("fulano")
        val beotrano = remoteViewOnB("beotrano")

        changeFulanosPassword()

        assertSignedOut(
            app = fulano,
            why = "B was told that A ended fulano's sessions",
        )
        assertStillSignedIn(
            app = beotrano,
            userId = DBReset.BEOTRANO_ID,
        )
    }

    @Test
    fun withoutNoticesBetweenTheInstances_theRemoteViewOnAnotherStaysSignedIn() {
        // why the notice exists: with none, B never learns of it
        twoInstances(
            eventsA = SessionEvents.LOCAL,
            eventsB = SessionEvents.LOCAL,
        )
        val fulano = remoteViewOnB("fulano")

        changeFulanosPassword()

        assertStillSignedIn(
            app = fulano,
            userId = DBReset.FULANO_ID,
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

        val newPassword = remoteViewOnB("fulano")
        val newRoles = remoteViewOnB("beotrano")
        val deleted = remoteViewOnB(
            userName = "temp",
            password = "t3mp",
        )
        val unchanged = remoteViewOnB("admin")

        // the instances cannot talk: what A ends meanwhile, nobody tells B
        link.drop()
        changeFulanosPassword()
        updateUser(
            entity = User().apply { id = DBReset.BEOTRANO_ID; roles = "MANAGER" },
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
            userId = DBReset.FULANO_ID,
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
        val fulano = remoteViewOnB("fulano")
        val beotrano = remoteViewOnB("beotrano")

        changeFulanosPassword()

        assertSignedOut(
            app = fulano,
            why = "B heard on the database that A ended fulano's sessions",
        )
        assertStillSignedIn(
            app = beotrano,
            userId = DBReset.BEOTRANO_ID,
        )
    }
}
