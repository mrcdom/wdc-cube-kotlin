package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.util.Defer
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.AbstractPresenter
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.FormParam
import br.com.wdc.framework.cube.Scope
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The smallest remote application: no places, a root scope with one field of a form and nothing else. */
internal open class TestRemoteApplication(id: String) : CubeApplication(listOf(TEST_ROOT)), RemoteApplication {

    class PageScope : Scope() {
        companion object {
            const val CLASS_ID = "0123456789ab"
        }

        /** What the user types in the page, kept for the next event. */
        var typed: String? by field(FormParam.asString("typed"), null)
    }

    val page = PageScope()

    /** What the page's presenter does when the user changes [PageScope.typed]: for the tests. */
    @Volatile
    var onTyped: suspend (String?) -> Unit = {}

    /** Binds the page's field to [onTyped]. */
    private class PagePresenter(app: TestRemoteApplication) :
        AbstractPresenter<TestRemoteApplication, PageScope>(app, app.page) {
        init {
            scope.onInput(scope::typed) { app.onTyped(it) }
        }
    }

    init {
        PagePresenter(this)
    }

    override val remote = RemoteApplicationSupport(id, this, content = page, security = TEST_SECURITY)

    val alerts = ArrayList<String>()

    override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
        alerts += message
        remote.browser.alertUnexpectedError(logger, message, e)
    }

    override fun updateHistory() = remote.updateHistory()

    /** Runs each time the presenters' derived fields are computed, before them: for the tests. */
    @Volatile
    var onCommitComputedState: () -> Unit = {}

    override fun commitComputedState() {
        onCommitComputedState()
        super.commitComputedState()
    }

    override fun release() = remote.release { super.release() }
}

/** A remote application whose client went away is released once past its life; a connected one gets more life. */
class ExpiredApplicationsTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    private val registry = RemoteHosting(TEST_SECURITY) { _, id -> TestRemoteApplication(id) }.registry()

    private val ids = mutableListOf<String>()

    @AfterTest
    fun release() = ids.forEach { registry.get(it)?.release() }

    private fun newApp(id: String) = registry.getOrCreate(id, emptyMap()).also { ids += id }

    @Test
    fun aNewSession_goesWhereTheClientIs_byTheStartEvent_orElseByTheHandshake() {
        val start = mapOf(RemoteBrowserPresenter.BROWSER_VSID to mapOf("p.path" to "#cart?sign=a"), "path" to "#home?sign=b")
        assertEquals("#cart?sign=a", RemoteApplicationRegistry.initialPath(start))
        // a client reconnecting to a session this host no longer has sends only its handshake
        assertEquals("#home?sign=b", RemoteApplicationRegistry.initialPath(mapOf("path" to "#home?sign=b")))
        assertNull(RemoteApplicationRegistry.initialPath(mapOf("path" to "")))
        assertNull(RemoteApplicationRegistry.initialPath(emptyMap()))
    }

    @Test
    fun aSessionThatSignsWithAnotherKeyThanItsRegistry_isRefused() {
        // the id is checked with the registry's key, the session's addresses with its own: they must be one
        val other = RemoteHosting(RemoteAppSecurity(RemoteAppSecurity.newKey())) { _, id -> TestRemoteApplication(id) }.registry()
        assertFailsWith<IllegalStateException> { other.getOrCreate("another-key", emptyMap()) }
        assertNull(other.get("another-key"), "the registry keeps no session it refused")
    }

    @Test
    fun theRegistry_makesOneApplicationPerSession() {
        val app = newApp("one-per-session")
        assertSame(app, registry.getOrCreate("one-per-session", emptyMap()))
        assertEquals(1, registry.activeSessionCount)
    }

    @Test
    fun theApplicationsAlive_areTheOnesMade_andNotTheOnesReleased() {
        val first = newApp("alive-first")
        val second = newApp("alive-second")
        assertEquals(setOf(first, second), registry.applications().toSet())

        first.release()

        assertEquals(listOf(second), registry.applications())
    }

    @Test
    fun pastItsLife_withoutASocket_theApplicationIsReleased() {
        val app = newApp("expired-without-socket")
        app.remote.expireMoment = System.currentTimeMillis() - 1

        registry.removeExpireds()

        assertNull(registry.get("expired-without-socket"))
    }

    @Test
    fun pastItsLife_withASocket_itGetsMoreLife() {
        val app = newApp("expired-with-socket")
        app.remote.wsSession = object : WebSocketConnection {
            override fun close(code: Int, reason: String) {}
            override fun sendText(text: String) {}
        }
        app.remote.expireMoment = System.currentTimeMillis() - 1

        registry.removeExpireds()

        assertNotNull(registry.get("expired-with-socket"))
        assertTrue(app.remote.expireMoment > System.currentTimeMillis())
    }

    @Test
    fun pastItsLife_onASocketThatClosed_theApplicationIsReleased_asOneWithNoSocket() {
        // the close of a socket may never be told to the session: it came before the socket was attached
        val app = newApp("expired-on-a-closed-socket")
        var open = true
        app.remote.wsSession = object : WebSocketConnection {
            override fun close(code: Int, reason: String) {}
            override fun sendText(text: String) {}
            override val isOpen: Boolean get() = open
        }
        app.remote.expireMoment = System.currentTimeMillis() - 1
        registry.removeExpireds()
        assertNotNull(registry.get("expired-on-a-closed-socket"), "open: its client is here")

        open = false
        app.remote.expireMoment = System.currentTimeMillis() - 1
        registry.removeExpireds()

        assertNull(registry.get("expired-on-a-closed-socket"))
        assertNull(app.remote.wsSession)
    }

    /** A session that outlives its connection, as a signed-in user's. */
    private class KeptApplication(id: String) : CubeApplication(listOf(TEST_ROOT)), RemoteApplication {
        override val remote = RemoteApplicationSupport(id, this, content = TestRemoteApplication.PageScope(), security = TEST_SECURITY)
        override fun keepsSessionWithoutConnection() = true
        override fun updateHistory() = remote.updateHistory()
        override fun release() = remote.release { super.release() }
    }

    @Test
    fun theRegistrysLifeSpan_isTheLifeOfTheSessionsItMakes() {
        for (lifeSpan in listOf(20.seconds, 10.minutes)) {
            val registry = RemoteHosting(TEST_SECURITY) { _, id -> KeptApplication(id) }.registry().apply { sessionLifeSpan = lifeSpan }
            val before = System.currentTimeMillis()
            val app = registry.getOrCreate("lives-$lifeSpan", emptyMap())
            try {
                // from the moment it is made, and again from each message
                fun assertLeft() {
                    val left = app.remote.expireMoment - before
                    assertTrue(left in lifeSpan.inWholeMilliseconds..lifeSpan.inWholeMilliseconds + 1_000, "$lifeSpan: $left ms")
                }
                assertLeft()
                app.remote.extendLife()
                assertLeft()
            } finally {
                app.release()
            }
        }
        assertEquals(RemoteApplicationSupport.DEFAULT_LIFE_SPAN, RemoteHosting(TEST_SECURITY) { _, id -> KeptApplication(id) }.registry().sessionLifeSpan)
    }

    @Test
    fun aLifeSpanOfZero_keepsNoSessionWithoutItsConnection_evenOneTheApplicationWouldKeep() {
        for ((lifeSpan, kept) in listOf(RemoteApplicationSupport.DEFAULT_LIFE_SPAN to true, Duration.ZERO to false)) {
            val registry = RemoteHosting(TEST_SECURITY) { _, id -> KeptApplication(id) }.registry().apply { sessionLifeSpan = lifeSpan }
            val app = registry.getOrCreate("kept-$kept", emptyMap())
            try {
                assertEquals(kept, registry.keepsWithoutConnection(app), "life span $lifeSpan")
                // its socket closed: past the wait for its client, it is released unless it outlives its connection
                app.remote.shortenLife()
                app.remote.expireMoment = System.currentTimeMillis() - 1
                registry.removeExpireds()
                assertEquals(kept, registry.get("kept-$kept") != null, "life span $lifeSpan")
            } finally {
                registry.get("kept-$kept")?.release()
            }
        }
        assertFailsWith<IllegalArgumentException> { registry.sessionLifeSpan = (-1).seconds }
    }

    @Test
    fun beforeItsLifeEnds_nothingHappens() {
        newApp("still-alive")
        registry.removeExpireds()
        assertNotNull(registry.get("still-alive"))
    }

    @Test
    fun aSession_isPastItsLifeOnlyAfterItsLastMoment() {
        val app = newApp("its-last-moment")
        app.remote.expireMoment = 1_000

        assertFalse(app.remote.isExpired(1_000))
        assertTrue(app.remote.isExpired(1_001))
    }

    @Test
    fun theCleanup_releasesWhatExpired_withoutBeingAsked() {
        Defer().use { cleanUp ->
            registry.init(RegistryWork.SCHEDULER, cleanUp, expiryInterval = 1.seconds)
            newApp("cleaned-up").remote.expireMoment = 0

            val deadline = System.currentTimeMillis() + 5_000
            while (registry.get("cleaned-up") != null && System.currentTimeMillis() < deadline) Thread.sleep(50)
            assertNull(registry.get("cleaned-up"))
        }
    }

    @Test
    fun theRegistry_startsOnceAtATime_andAStartStopsOnlyItself() {
        val first = Defer()
        registry.init(RegistryWork.SCHEDULER, first)
        assertFailsWith<IllegalStateException> { registry.init(RegistryWork.SCHEDULER, Defer()) }
        first.run()

        Defer().use { second ->
            registry.init(RegistryWork.SCHEDULER, second)
            first.run() // the earlier start's clean-up, run again late: the start in force goes on
            assertFailsWith<IllegalStateException>("still started") { registry.init(RegistryWork.SCHEDULER, Defer()) }
        }
        Defer().use { registry.init(RegistryWork.SCHEDULER, it) }
    }

    @Test
    fun anExpiryIntervalThatIsNotPositive_isRefused_andStartsNothing() {
        assertFailsWith<IllegalArgumentException> {
            registry.init(RegistryWork.SCHEDULER, Defer(), expiryInterval = Duration.ZERO)
        }
        Defer().use { registry.init(RegistryWork.SCHEDULER, it) }
    }

    /** An application that cannot go anywhere: its first navigation fails. */
    private class StuckApplication(id: String) : CubeApplication(listOf(TEST_ROOT)), RemoteApplication, RootStep {
        var released = false

        override val remote = RemoteApplicationSupport(
            id = id,
            app = this,
            content = TestRemoteApplication.PageScope(),
        security = TEST_SECURITY,
    )

        /** What the host told of: the failure it met. */
        var failure: Throwable? = null

        override suspend fun atTheRoot(initialization: Boolean): Unit = throw IllegalStateException("nowhere to go")

        override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
            failure = e
        }

        override fun release() {
            released = true
            remote.release { super.release() }
        }
    }

    @Test
    fun aSessionThatFailsToStart_isReleased_andTheRegistryDoesNotKeepIt() {
        val made = ArrayList<StuckApplication>()
        val stuck = RemoteHosting(TEST_SECURITY) { _, id -> StuckApplication(id).also { made += it } }.registry()

        // made for the handshake, it starts with the first message after it
        val client = TestClient(stuck)
        val app = client.makeSession() as StuckApplication
        val line = client.open()
        assertTrue(client.hello())
        assertTrue(!client.send(mapOf("requestId" to 1.0, "event" to emptyList<String>())), "the message was not carried out")

        assertEquals("nowhere to go", assertNotNull(app.failure).cause?.message)
        assertEquals(listOf(RemoteProtocol.CLOSE_SESSION_NOT_MADE), line.closes.toList(), "its page connects again to make it")
        assertTrue(made.single().released)
        assertNull(stuck.get(client.appId))
        assertEquals(0, stuck.activeSessionCount)
    }
}
