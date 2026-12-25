package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.CubeTreePlace
import br.com.wdc.framework.cube.EmptyScope
import br.com.wdc.framework.cube.Scope
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class SlowApplication(id: String) : CubeApplication(listOf(SLOW_ROOT, SLOW_NEXT)), RemoteApplication {

    class SlowScope : Scope() {
        companion object {
            const val CLASS_ID = "5a5a5a5a5a5a"
        }

        var loading: Boolean by prop(false)
        var done: Boolean by prop(false)
        var step: String? by prop(null)
        val onGo = event(1)
        val onLoad = event(2)
        val onNavigate = event(3)
        val onFlip = event(4)
        val onRemember = event(5)
    }

    class SlowPresenter(app: SlowApplication) : AbstractCubePresenter<SlowApplication, SlowScope>(app, app.page) {

        /** A counted load, as a navigation's: its answer waits for [SlowApplication.loaded]. */
        private val load = delivery<Boolean> { scope.done = it }

        init {
            scope.onGo.bind { go() }
            scope.onLoad.bind { startLoad() }
            scope.onNavigate.bind { navigateAndLoad() }
            scope.onFlip.bind { flipAndWait() }
            scope.onRemember.bind { remember() }
        }

        /** Only the client's storage changes, and then the action waits. */
        private suspend fun remember() {
            app.remote.clientStorage.session().set("remembered", "yes")
            app.server.await()
        }

        /** A real navigation, which stops halfway ([SlowApplication.midway]) and then starts its screen's load. */
        private suspend fun flipAndWait() {
            app.flip("next")
            scope.loading = true
            app.server.await()
            scope.loading = false
        }

        private suspend fun go() {
            // the address changes too, as in a navigation: the progress carries it, as any message
            app.updateHistory()
            scope.loading = true
            app.server.await()
            scope.loading = false
            scope.done = true
        }

        private suspend fun startLoad() {
            load.start { app.loaded.await(); true }
            scope.loading = true
            app.server.await()
            scope.loading = false
        }

        /** As a navigation accepted that starts the loads of its screen, and then waits. */
        private suspend fun navigateAndLoad() {
            app.updateHistory()
            load.start { app.loaded.await(); true }
            scope.loading = true
            app.server.await()
            scope.loading = false
        }

        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean) = true
    }

    /** The place a navigation goes to: it builds the screen, stops halfway, and starts a counted load at its commit. */
    class NextPresenter(app: SlowApplication) : AbstractCubePresenter<SlowApplication, EmptyScope>(app, EmptyScope()) {

        private val load = delivery<Boolean> { app.page.done = it }

        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean): Boolean {
            app.page.step = "next"
            app.midway.await()
            load.start { app.loaded.await(); true }
            return true
        }
    }

    val page = SlowScope()
    val midway = CompletableDeferred<Unit>()
    val server = CompletableDeferred<Unit>()
    val loaded = CompletableDeferred<Unit>()
    val computed = AtomicInteger()

    override val remote = RemoteApplicationSupport(id, this, content = page, security = TEST_SECURITY)

    override fun updateHistory() = remote.updateHistory()

    override fun commitComputedState() {
        computed.incrementAndGet()
        super.commitComputedState()
    }

    override fun release() {
        remote.release()
        super.release()
    }
}

private val SLOW_ROOT = CubeTreePlace.root("slow") { app: SlowApplication -> SlowApplication.SlowPresenter(app) }
private val SLOW_NEXT = SLOW_ROOT.child("next") { app: SlowApplication -> SlowApplication.NextPresenter(app) }

/**
 * What an action changes while it runs goes to the client before its answer: the user sees the
 * progress of a slow action (a sign-in's "loading").
 */
class ProgressFlushTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    private val registry = RemoteApplicationRegistry(TEST_SECURITY, ::SlowApplication)
    private lateinit var app: SlowApplication

    @AfterTest
    fun stop() {
        registry.stopFlushing()
        if (::app.isInitialized) {
            app.server.complete(Unit)
            app.loaded.complete(Unit)
            app.midway.complete(Unit)
            app.release()
        }
    }

    private lateinit var client: TestClient

    /** The client connects through the host's dispatcher, and its first message starts the session. */
    private fun connect(): LinkedBlockingQueue<String> {
        client = TestClient(registry)
        app = client.makeSession() as SlowApplication
        val line = client.open()
        client.hello()
        client.send(mapOf("requestId" to 1.0, "storage" to emptyMap<String, Any>()))
        line.queue.clear()
        return line.queue
    }

    private fun scopeOf(message: String) = JsonParser.parseString(message).asJsonObject["scopes"]?.asJsonArray
        ?.map { it.asJsonObject }?.firstOrNull { it["#"].asString.startsWith("5a5a5a5a5a5a") }

    @Test
    fun whatAnActionChangesWhileItWaits_goesOutAtOnce_withTheAddress_underTheLastRequestAnswered() {
        val sent = connect()
        val view = assertNotNull(app.remote.liveViews().firstOrNull { it.scope === app.page }).instanceId
        // the registry flushes: the progress goes as the scope changes, with no flush asked for here
        registry.startFlushing()

        val running = thread(isDaemon = true) {
            client.send(mapOf("requestId" to 2.0, "event" to listOf("$view:1")))
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!app.page.loading) {
            assertTrue(System.nanoTime() < deadline, "the action started")
            Thread.sleep(5)
        }
        val computedBefore = app.computed.get()

        val progress = assertNotNull(sent.poll(2, TimeUnit.SECONDS), "the progress went out while the action ran")
        assertEquals(1L, JsonParser.parseString(progress).asJsonObject["requestId"].asLong, "under the last request answered")
        assertEquals(true, assertNotNull(scopeOf(progress))["loading"].asBoolean)
        assertNotNull(JsonParser.parseString(progress).asJsonObject["uri"], "the address changed: the progress carries it")
        assertEquals(computedBefore, app.computed.get(), "the derived fields wait for the answer")

        app.server.complete(Unit)
        running.join(5_000)
        val answer = assertNotNull(sent.poll(2, TimeUnit.SECONDS), "the answer")
        assertEquals(2L, JsonParser.parseString(answer).asJsonObject["requestId"].asLong)
        assertNotNull(JsonParser.parseString(answer).asJsonObject["uri"], "the action ended: the answer publishes the address again")
        val scope = assertNotNull(scopeOf(answer))
        assertEquals(false, scope["loading"].asBoolean)
        assertEquals(true, scope["done"].asBoolean)
        assertTrue(app.computed.get() > computedBefore, "and the answer computed them")
    }

    @Test
    fun whileACountedLoadIsOnItsWay_theProgressGoes_andSaysMoreIsComing() {
        val sent = connect()
        val view = assertNotNull(app.remote.liveViews().firstOrNull { it.scope === app.page }).instanceId

        val running = thread(isDaemon = true) {
            client.send(mapOf("requestId" to 2.0, "event" to listOf("$view:2")))
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!app.page.loading) {
            assertTrue(System.nanoTime() < deadline, "the action started")
            Thread.sleep(5)
        }
        assertTrue(app.deliveriesPending > 0, "the load is counted")

        // no navigation: the client draws it at once, and is told the load is on its way
        app.remote.flushDirtyViews()
        val progress = JsonParser.parseString(assertNotNull(sent.poll(2, TimeUnit.SECONDS), "the progress")).asJsonObject
        assertEquals(1L, progress["requestId"].asLong)
        assertEquals(true, progress["pending"]?.asBoolean, "more is coming")
        assertNull(progress["uri"], "the address did not change")

        app.server.complete(Unit)
        running.join(5_000)
        val answer = JsonParser.parseString(assertNotNull(sent.poll(2, TimeUnit.SECONDS), "the answer")).asJsonObject
        assertEquals(2L, answer["requestId"].asLong)
        assertEquals(true, answer["pending"]?.asBoolean, "the answer tells the client the load is still on its way")

        app.loaded.complete(Unit)
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (app.deliveriesPending > 0) {
            assertTrue(System.nanoTime() < until, "the load was answered")
            Thread.sleep(5)
        }
        app.remote.flushDirtyViews()
        val settled = JsonParser.parseString(assertNotNull(sent.poll(2, TimeUnit.SECONDS), "nothing more is coming")).asJsonObject
        assertEquals(false, settled["pending"]?.asBoolean)
    }

    @Test
    fun aNavigationThatStartsCountedLoads_sendsItsProgressWithTheAddressAndPending_soTheClientHoldsIt() {
        val sent = connect()
        val view = assertNotNull(app.remote.liveViews().firstOrNull { it.scope === app.page }).instanceId

        val running = thread(isDaemon = true) {
            client.send(mapOf("requestId" to 2.0, "event" to listOf("$view:3")))
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!app.page.loading) {
            assertTrue(System.nanoTime() < deadline, "the action started")
            Thread.sleep(5)
        }

        app.remote.flushDirtyViews()
        val progress = JsonParser.parseString(assertNotNull(sent.poll(2, TimeUnit.SECONDS), "the progress")).asJsonObject
        // the pair that makes the client hold the screen until its data come (ADR 0051), as any message
        assertNotNull(progress["uri"], "the navigation's address")
        assertEquals(true, progress["pending"]?.asBoolean, "and its loads on their way")

        app.server.complete(Unit)
        running.join(5_000)
        assertNotNull(sent.poll(2, TimeUnit.SECONDS), "the answer")
    }

    @Test
    fun aNavigationHalfway_sendsNoProgress_andOnceItIsAccepted_itsScreenGoesHeld() {
        val sent = connect()
        val view = assertNotNull(app.remote.liveViews().firstOrNull { it.scope === app.page }).instanceId

        val running = thread(isDaemon = true) {
            client.send(mapOf("requestId" to 2.0, "event" to listOf("$view:4")))
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (app.page.step == null) {
            assertTrue(System.nanoTime() < deadline, "the navigation built its screen")
            Thread.sleep(5)
        }
        assertTrue(app.isNavigating)

        // the screen is half built, and a failure would undo it: nothing goes yet
        app.remote.flushDirtyViews()
        assertNull(sent.poll(200, TimeUnit.MILLISECONDS), "no progress while the navigation runs")

        app.midway.complete(Unit)
        while (!app.page.loading) {
            assertTrue(System.nanoTime() < deadline, "the navigation ended")
            Thread.sleep(5)
        }
        assertTrue(!app.isNavigating && app.deliveriesPending > 0, "accepted, with its load on its way")

        app.remote.flushDirtyViews()
        val progress = JsonParser.parseString(assertNotNull(sent.poll(2, TimeUnit.SECONDS), "the progress")).asJsonObject
        assertEquals(1L, progress["requestId"].asLong)
        assertTrue(progress["uri"].asString.startsWith("next"), "the navigation's address")
        assertEquals(true, progress["pending"]?.asBoolean, "and its load on its way: the client holds the screen")
        assertEquals("next", assertNotNull(scopeOf(progress.toString()))["step"].asString)

        app.server.complete(Unit)
        running.join(5_000)
        assertNotNull(sent.poll(2, TimeUnit.SECONDS), "the answer")
    }

    @Test
    fun aNavigationTheServerRuns_offTheTurnOfTheMessages_isNotFlushedHalfway() {
        val sent = connect()

        // as an action the server starts (a sign-out of a user whose access ended), with no client message running
        val running = thread(isDaemon = true) { kotlinx.coroutines.runBlocking { app.runAction { app.flip("next") } } }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (app.page.step == null) {
            assertTrue(System.nanoTime() < deadline, "the navigation built its screen")
            Thread.sleep(5)
        }
        app.remote.flushDirtyViews()
        assertNull(sent.poll(200, TimeUnit.MILLISECONDS), "nothing of a screen half built")

        app.midway.complete(Unit)
        running.join(5_000)
        app.remote.flushDirtyViews()
        val flushed = JsonParser.parseString(assertNotNull(sent.poll(2, TimeUnit.SECONDS), "the screen, once accepted")).asJsonObject
        assertTrue(flushed["uri"].asString.startsWith("next"))
        assertEquals(true, flushed["pending"]?.asBoolean)
    }

    @Test
    fun aViewThatChangesWhileAMessageRuns_asksForAFlushAtOnce() {
        val sent = connect()
        val view = assertNotNull(app.remote.liveViews().firstOrNull { it.scope === app.page }).instanceId
        registry.startFlushing()
        val before = app.remote.lastFlushSoonNanos

        val running = thread(isDaemon = true) {
            client.send(mapOf("requestId" to 2.0, "event" to listOf("$view:1")))
        }
        assertNotNull(sent.poll(2, TimeUnit.SECONDS), "the progress")
        assertTrue(app.remote.lastFlushSoonNanos != before, "the change asked for a flush at once, not only the sweep")

        app.server.complete(Unit)
        running.join(5_000)
    }

    @Test
    fun aStorageThatChangesWhileAMessageRuns_asksForAFlushAtOnce() {
        val sent = connect()
        val view = assertNotNull(app.remote.liveViews().firstOrNull { it.scope === app.page }).instanceId
        registry.startFlushing()
        val before = app.remote.lastFlushSoonNanos

        val running = thread(isDaemon = true) {
            client.send(mapOf("requestId" to 2.0, "event" to listOf("$view:5")))
        }
        assertNotNull(sent.poll(2, TimeUnit.SECONDS), "the storage, before the action ends")
        assertTrue(app.remote.lastFlushSoonNanos != before, "a change of the storage asks for a flush at once, as a view's")

        app.server.complete(Unit)
        running.join(5_000)
    }

    @Test
    fun aFlushWithNoMessageRunning_stillComputesAndPublishes() {
        val sent = connect()
        val before = app.computed.get()
        app.page.done = true
        app.remote.flushDirtyViews()
        val flushed = assertNotNull(sent.poll(2, TimeUnit.SECONDS))
        assertEquals(true, assertNotNull(scopeOf(flushed))["done"].asBoolean)
        assertTrue(app.computed.get() > before)
    }
}
