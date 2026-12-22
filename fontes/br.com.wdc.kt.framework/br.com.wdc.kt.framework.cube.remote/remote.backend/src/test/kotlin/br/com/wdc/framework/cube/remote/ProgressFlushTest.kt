package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.CubeTreePlace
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

internal class SlowApplication(id: String) : CubeApplication(listOf(SLOW_ROOT)), RemoteApplication {

    class SlowScope : Scope() {
        companion object {
            const val CLASS_ID = "5a5a5a5a5a5a"
        }

        var loading: Boolean by field(false)
        var done: Boolean by field(false)
        val onGo = event(1)
        val onLoad = event(2)
    }

    class SlowPresenter(app: SlowApplication) : AbstractCubePresenter<SlowApplication, SlowScope>(app, app.page) {

        /** A counted load, as a navigation's: its answer waits for [SlowApplication.loaded]. */
        private val load = delivery<Boolean> { scope.done = it }

        init {
            scope.onGo.bind { go() }
            scope.onLoad.bind { startLoad() }
        }

        private suspend fun go() {
            // the address changes too, as in a navigation: the answer publishes it, never the progress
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

        override suspend fun applyParameters(intent: CubeIntent, initialization: Boolean, deepest: Boolean) = true
    }

    val page = SlowScope()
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

/**
 * What an action changes while it runs goes to the client before its answer, as in the Java version: the user sees the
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
        if (::app.isInitialized) {
            app.server.complete(Unit)
            app.loaded.complete(Unit)
            app.release()
        }
    }

    private fun newClientKey(): String {
        val pair = java.security.KeyPairGenerator.getInstance("EC")
            .apply { initialize(java.security.spec.ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        return java.util.Base64.getEncoder().encodeToString(pair.public.encoded)
    }

    private fun connect(): LinkedBlockingQueue<String> {
        val sent = LinkedBlockingQueue<String>()
        app = registry.getOrCreate("progress", emptyMap()) as SlowApplication
        app.remote.wsSession = object : WebSocketConnection {
            override fun close(code: Int, reason: String) {}
            override fun sendText(text: String) {
                sent += text
            }
        }
        app.remote.sendResponse(mapOf("requestId" to 0.0, "ping" to true, "protocol" to RemoteProtocol.VERSION, "clientKey" to newClientKey()))
        app.remote.sendResponse(mapOf("requestId" to 1.0, "storage" to emptyMap<String, Any>()))
        sent.clear()
        return sent
    }

    private fun scopeOf(message: String) = JsonParser.parseString(message).asJsonObject["scopes"]?.asJsonArray
        ?.map { it.asJsonObject }?.firstOrNull { it["#"].asString.startsWith("5a5a5a5a5a5a") }

    @Test
    fun whatAnActionChangesWhileItWaits_goesOutBeforeItsAnswer_underTheLastRequestAnswered() {
        val sent = connect()
        val view = assertNotNull(app.remote.liveViews().firstOrNull { it.scope === app.page }).instanceId

        val running = thread(isDaemon = true) {
            app.remote.sendResponse(mapOf("requestId" to 2.0, "event" to listOf("$view:1")))
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!app.page.loading) {
            assertTrue(System.nanoTime() < deadline, "the action started")
            Thread.sleep(5)
        }
        val computedBefore = app.computed.get()

        // the registry's flush, while the action waits on the server
        app.remote.flushDirtyViews()
        val progress = assertNotNull(sent.poll(2, TimeUnit.SECONDS), "the progress went out while the action ran")
        assertEquals(1L, JsonParser.parseString(progress).asJsonObject["requestId"].asLong, "under the last request answered")
        assertEquals(true, assertNotNull(scopeOf(progress))["loading"].asBoolean)
        assertNull(JsonParser.parseString(progress).asJsonObject["uri"], "the address goes with the answer")
        assertEquals(computedBefore, app.computed.get(), "the derived fields wait for the answer")

        app.server.complete(Unit)
        running.join(5_000)
        val answer = assertNotNull(sent.poll(2, TimeUnit.SECONDS), "the answer")
        assertEquals(2L, JsonParser.parseString(answer).asJsonObject["requestId"].asLong)
        assertNotNull(JsonParser.parseString(answer).asJsonObject["uri"], "the answer publishes the address")
        val scope = assertNotNull(scopeOf(answer))
        assertEquals(false, scope["loading"].asBoolean)
        assertEquals(true, scope["done"].asBoolean)
        assertTrue(app.computed.get() > computedBefore, "and the answer computed them")
    }

    @Test
    fun whileACountedLoadIsOnItsWay_noProgressGoes_theAnswerMakesTheClientHold() {
        val sent = connect()
        val view = assertNotNull(app.remote.liveViews().firstOrNull { it.scope === app.page }).instanceId

        val running = thread(isDaemon = true) {
            app.remote.sendResponse(mapOf("requestId" to 2.0, "event" to listOf("$view:2")))
        }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!app.page.loading) {
            assertTrue(System.nanoTime() < deadline, "the action started")
            Thread.sleep(5)
        }
        assertTrue(app.deliveriesPending > 0, "the load is counted")

        // drawn at once, a progress would show the screen without its data: the answer, with `pending`, holds it
        app.remote.flushDirtyViews()
        assertNull(sent.poll(200, TimeUnit.MILLISECONDS), "no progress while the load is on its way")

        app.server.complete(Unit)
        running.join(5_000)
        val answer = JsonParser.parseString(assertNotNull(sent.poll(2, TimeUnit.SECONDS), "the answer")).asJsonObject
        assertEquals(2L, answer["requestId"].asLong)
        assertEquals(true, answer["pending"]?.asBoolean, "the answer tells the client the load is on its way")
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
