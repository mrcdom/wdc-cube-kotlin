package br.com.wdc.store.backend.cluster

import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.log.Slf4jLogFactory
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.commons.util.Defer
import br.com.wdc.framework.cube.remote.RemoteAppSecurity
import br.com.wdc.framework.cube.remote.RemoteApplicationRegistry
import br.com.wdc.store.domain.security.AuthenticationService
import br.com.wdc.store.domain.security.CryptoProvider
import br.com.wdc.store.domain.security.JceCryptoProvider
import br.com.wdc.store.persistence.StoreDSLContext
import br.com.wdc.store.persistence.StoreRepositoryBootstrap
import br.com.wdc.store.persistence.concurrent.ScheduledExecutorAdapter
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER
import br.com.wdc.store.persistence.scheme.tables.references.EN_USER_SESSION
import br.com.wdc.store.persistence.security.AuthenticationServiceImpl
import br.com.wdc.store.persistence.security.PasswordVerifiers
import br.com.wdc.store.presentation.presenter.open.login.LoginScope
import br.com.wdc.store.presentation.presenter.restricted.home.HomeScope
import br.com.wdc.store.scripts.sgbd.DBCreate
import br.com.wdc.store.scripts.sgbd.DBReset
import br.com.wdc.store.view.remote.RemoteRootPresenter
import br.com.wdc.store.view.remote.RemoteUserSessions
import io.javalin.Javalin
import java.time.Duration
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.runBlocking
import org.h2.jdbcx.JdbcConnectionPool

/**
 * Two backend instances on one database, joined by their mesh, with real servers on free ports. Instance A ends a
 * user's sessions, as the API does when the user's password, roles or login change; instance B holds the remote views.
 * The mesh tells B, which signs that user's remote view out; and when an instance connects to B — what it published
 * before may have been missed — B lets go of its copies of the sessions, and each of its remote views asks for its own
 * session again, from the database.
 */
class RemoteViewsAcrossTheMeshTest {

    private companion object {
        const val SECRET = "remote-views-across-the-mesh-secret-0123456789"

        const val SESSION_EXPIRED = 7

        val FAST = ClusterMesh.Timing(
            firstRetry = Duration.ofMillis(100),
            maxRetry = Duration.ofMillis(500),
            ping = Duration.ofMillis(500),
            handshake = Duration.ofMillis(600),
        )
    }

    private class Node(val cluster: StoreCluster, val server: Javalin) {
        val address: String get() = "ws://127.0.0.1:${server.port()}"
        val auth = AuthenticationServiceImpl(
            jwtSecret = SECRET,
            sessionEvents = cluster.sessionEvents,
        )

        fun stop() {
            cluster.mesh.close()
            server.stop()
        }
    }

    private val cleanUp = Defer()
    private val nodes = ArrayList<Node>()
    private val registryB = RemoteApplicationRegistry(::RemoteRootPresenter)

    @BeforeTest
    fun start() {
        Log.setFactory(Slf4jLogFactory())
        JsonInputFactory.installCommon()
        JsonOutputFactory.installCommon()
        CryptoProvider.BEAN.set(JceCryptoProvider())
        cleanUp.push { CryptoProvider.BEAN.set(null) }
        val executor = Executors.newSingleThreadScheduledExecutor()
        ScheduledExecutor.BEAN.set(ScheduledExecutorAdapter(executor))
        cleanUp.push {
            ScheduledExecutor.BEAN.set(null)
            executor.shutdownNow()
        }

        val pool = JdbcConnectionPool.create("jdbc:h2:mem:remote-views-across-the-mesh;DB_CLOSE_DELAY=-1", "sa", "sa")
        cleanUp.push { pool.dispose() }
        pool.connection.use { connection -> DBCreate().withConnection(connection).withReset().run() }
        StoreRepositoryBootstrap.initialize(pool, cleanUp = cleanUp)
    }

    @AfterTest
    fun stop() {
        registryB.applications().forEach { it.release() }
        AuthenticationService.BEAN.set(null)
        nodes.forEach { it.stop() }
        cleanUp.run()
    }

    private fun node(): Node {
        val mesh = ClusterMesh(ClusterKey.from(SECRET), timing = FAST)
        val server = Javalin.create { mesh.configure(it) }.start("127.0.0.1", 0)
        return Node(StoreCluster(mesh), server).also { nodes += it }
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < until) {
            if (condition()) return
            Thread.sleep(50)
        }
        fail("timed out waiting: $what")
    }

    /** Instances A and B, connected; B's remote views follow B's authentication service. */
    private fun twoInstances(): Pair<Node, Node> {
        val a = node()
        val b = node()
        cleanUp.push(RemoteUserSessions(registryB).follow(b.auth)::close)
        val peers = listOf(a.address, b.address)
        a.cluster.mesh.start(peers)
        b.cluster.mesh.start(peers)
        waitFor("both connected") { a.cluster.mesh.readyLinks == 1 && b.cluster.mesh.readyLinks == 1 }
        // what the first connection made B check is done before anyone signs in
        Thread.sleep(200)
        return a to b
    }

    /** A remote view on instance B, with [userName] signed in on it (the seed's password is the login). */
    private fun remoteViewOn(b: Node, userName: String): RemoteRootPresenter {
        AuthenticationService.BEAN.set(b.auth)
        val app = registryB.getOrCreate(RemoteAppSecurity.newSessionId(), emptyMap()) as RemoteRootPresenter
        // a session goes where its client is with the first message after the handshake: here, with no client, at once
        runBlocking { app.remote.safeGo(null) }
        val login = app.scope.content as? LoginScope ?: fail("a new remote view shows the login")
        login.userName = userName
        login.password = userName
        runBlocking { login.onEnter() }
        assertNotNull(app.subject, "$userName is signed in on B")
        return app
    }

    private fun assertSignedOut(app: RemoteRootPresenter) {
        waitFor("the remote view to be signed out") { app.subject == null && app.scope.content is LoginScope }
        assertEquals(SESSION_EXPIRED, (app.scope.content as LoginScope).error?.code, "the login says the session expired")
    }

    private fun assertStillSignedIn(app: RemoteRootPresenter, userId: Long) {
        // whatever was asked of the application has run: its actions run one after the other
        runBlocking { app.launchNavigation { }.join() }
        assertEquals(userId, app.subject?.id)
        assertTrue(app.scope.content is HomeScope)
    }

    @Test
    fun sessionsEndedOnOneInstance_signOutTheUsersRemoteViewOnAnother_andOnlyTheirs() {
        val (a, b) = twoInstances()
        val fulano = remoteViewOn(
            b = b,
            userName = "fulano",
        )
        val beotrano = remoteViewOn(
            b = b,
            userName = "beotrano",
        )

        // what the API does on A when fulano's password changes: the change, and the end of the user's sessions
        // (a notice alone signs no one out: a page stays while its user is what they signed in as)
        StoreDSLContext.BEAN.get().update(EN_USER)
            .set(EN_USER.PASSWORD, PasswordVerifiers.fromPassword("an0ther-password"))
            .where(EN_USER.ID.eq(DBReset.FULANO_ID))
            .execute()
        runBlocking { a.auth.endSessionsOf(DBReset.FULANO_ID) }

        assertSignedOut(fulano)
        assertStillSignedIn(
            app = beotrano,
            userId = DBReset.BEOTRANO_ID,
        )
    }

    @Test
    fun aLateNotice_signsOutNoOneWhoSignedInAfterTheChange() {
        // a notice names a user, not a moment, and may come late: a page signed in after the change has a session of
        // its own, which the change did not end
        val (a, b) = twoInstances()
        val heard = java.util.concurrent.atomic.AtomicInteger()
        b.auth.onUserSessionsEnded { heard.incrementAndGet() }.use {
            runBlocking { a.auth.endSessionsOf(DBReset.FULANO_ID) }
            waitFor("the notice to reach the other instance") { heard.get() > 0 }
        }
        val fulano = remoteViewOn(
            b = b,
            userName = "fulano",
        )

        // the same notice again, late
        runBlocking { fulano.signOutUser(DBReset.FULANO_ID).join() }

        assertStillSignedIn(
            app = fulano,
            userId = DBReset.FULANO_ID,
        )
    }

    @Test
    fun whenAnInstanceConnects_theRemoteViewsCheckTheirUsers_andTheOnesThatChangedAreSignedOut() {
        val (_, b) = twoInstances()
        val fulano = remoteViewOn(
            b = b,
            userName = "fulano",
        )
        val beotrano = remoteViewOn(
            b = b,
            userName = "beotrano",
        )

        // fulano's sessions are ended in the database, as a change of his password on another instance ends them, and
        // nobody tells B: the notice was lost on the way, and B still holds its copy of the session
        StoreDSLContext.BEAN.get().deleteFrom(EN_USER_SESSION)
            .where(EN_USER_SESSION.USERID.eq(DBReset.FULANO_ID))
            .execute()
        assertStillSignedIn(
            app = fulano,
            userId = DBReset.FULANO_ID,
        )

        // an instance connects to B: whatever it published before, B may have missed
        val c = node()
        c.cluster.mesh.start(listOf(b.address))
        waitFor("c connected to b") { c.cluster.mesh.readyLinks == 1 }

        assertSignedOut(fulano)
        assertStillSignedIn(
            app = beotrano,
            userId = DBReset.BEOTRANO_ID,
        )
        assertNull(fulano.subject)
    }
}
