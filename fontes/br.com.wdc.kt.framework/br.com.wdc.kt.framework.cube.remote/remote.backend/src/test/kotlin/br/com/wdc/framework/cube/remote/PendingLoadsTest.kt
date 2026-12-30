package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.AbstractCubePresenter
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.EmptyScope
import br.com.wdc.framework.cube.Scope
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** While a load off the turn is on its way, the host tells its client more is coming, and then that nothing is. */
class PendingLoadsTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    private class LoadingApplication(id: String) : CubeApplication(listOf(TEST_ROOT)), RemoteApplication {
        class PageScope : Scope() {
            companion object {
                const val CLASS_ID = "0123456789ab"
            }
        }

        val page = PageScope()

        override val remote = RemoteApplicationSupport(id, this, content = page, security = TEST_SECURITY)

        private val offTurn = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** A presenter that loads, its answer given by the test. */
        val loader = Loader(this)

        override fun startOffTurn(call: suspend () -> Unit) {
            offTurn.launch { call() }
        }

        override fun deliveriesSettled() = remote.deliveriesSettled()

        override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
            logger.error(message, e)
        }

        override fun updateHistory() = remote.updateHistory()

        override fun release() {
            offTurn.cancel()
            remote.release { super.release() }
        }
    }

    private class Loader(app: LoadingApplication) : AbstractCubePresenter<LoadingApplication, EmptyScope>(app, EmptyScope()) {
        val load = delivery<String> {}

        /** A load that only completes the screen. */
        val extra = delivery<String> {}.complementary()
    }

    private val registry = RemoteHosting(TEST_SECURITY) { _, id -> LoadingApplication(id) }.registry()
    private val work = RegistryWork(registry)
    private val dispatcher = RemoteDispatcher(registry)
    private val apps = ArrayList<LoadingApplication>()
    private val clients = HashMap<String, TestClient>()

    @AfterTest
    fun stop() {
        work.stop()
        apps.forEach { it.release() }
    }

    /** A session the host has, and its client's socket, whose messages go to [toClient]. */
    private fun newApp(toClient: LinkedBlockingQueue<String>): LoadingApplication {
        val client = TestClient(registry, dispatcher = dispatcher)
        val app = client.makeSession() as LoadingApplication
        apps += app
        clients[app.remote.id] = client
        client.open(also = toClient)
        return app
    }

    private fun clientOf(app: LoadingApplication) = clients.getValue(app.remote.id)

    /** The client's socket: the last one it opened. */
    private fun socketOf(app: LoadingApplication) = clientOf(app).connection as TestConnection

    private fun hello(app: LoadingApplication) = clientOf(app).hello()

    /** The socket dropped, and the client opens another one, whose messages go to [toClient] too. */
    private fun reconnect(app: LoadingApplication, toClient: LinkedBlockingQueue<String>) {
        val client = clientOf(app)
        client.close()
        client.open(also = toClient)
    }

    private fun pendingOf(message: String) = JsonParser.parseString(message).asJsonObject["pending"]?.asBoolean

    private fun uriOf(message: String) = JsonParser.parseString(message).asJsonObject["uri"]?.asString

    /** The bridges' keep-alive: event 2 of the browser's view, nothing the user did. */
    private fun keepAlive(app: LoadingApplication, requestId: Double) = clientOf(app).send(
        mapOf("requestId" to requestId, "event" to listOf("${RemoteBrowserPresenter.BROWSER_VSID}:2")),
    )

    @Test
    fun aMessageSent_whileALoadIsOnItsWay_saysMoreIsComing_andTheFlushAfterItSaysNothingIs() {
        val toClient = LinkedBlockingQueue<String>()
        val app = newApp(toClient)
        work.start()
        val answer = CompletableDeferred<String>()

        app.loader.load.start { answer.await() }
        hello(app)

        val first = assertNotNull(toClient.poll(2, TimeUnit.SECONDS))
        assertEquals(true, pendingOf(first), first)
        // the message that starts the session: until it, no flush writes to the client
        keepAlive(app, 1.0)
        assertNotNull(toClient.poll(2, TimeUnit.SECONDS))

        answer.complete("done")
        val settled = assertNotNull(toClient.poll(2, TimeUnit.SECONDS), "the flush that says nothing more is coming")
        assertEquals(false, pendingOf(settled), settled)
        assertNull(toClient.poll(300, TimeUnit.MILLISECONDS), "nothing more")
    }

    @Test
    fun theMessageThatSaysNothingMoreIsComing_whenItCouldNotBeSent_isSaidByTheNextOne() {
        val toClient = LinkedBlockingQueue<String>()
        val app = newApp(toClient)
        val answer = CompletableDeferred<String>()
        app.loader.load.start { answer.await() }
        hello(app)
        assertEquals(true, pendingOf(assertNotNull(toClient.poll(2, TimeUnit.SECONDS))))
        answer.complete("done")
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        while (app.deliveriesPending > 0 && System.nanoTime() < deadline) Thread.sleep(10)
        assertEquals(0, app.deliveriesPending)

        val socket = socketOf(app)
        socket.failing = true
        keepAlive(app, 1.0)
        assertEquals(1, socket.failedSends.get(), "the answer did not go")

        socket.failing = false
        keepAlive(app, 2.0)
        val next = assertNotNull(toClient.poll(2, TimeUnit.SECONDS))
        assertEquals(false, pendingOf(next), next)
    }

    @Test
    fun withNoLoadOnItsWay_aMessageSaysNothingOfIt() {
        val toClient = LinkedBlockingQueue<String>()
        val app = newApp(toClient)

        hello(app)

        val first = assertNotNull(toClient.poll(2, TimeUnit.SECONDS))
        assertNull(pendingOf(first), first)
    }

    @Test
    fun aComplementaryLoad_aloneSaysNothing() {
        val toClient = LinkedBlockingQueue<String>()
        val app = newApp(toClient)
        val answer = CompletableDeferred<String>()

        app.loader.extra.start { answer.await() }
        hello(app)

        val first = assertNotNull(toClient.poll(2, TimeUnit.SECONDS))
        assertNull(pendingOf(first), first)
        answer.complete("done")
    }

    @Test
    fun nothingMoreIsComing_onceTheCountedLoadsAreAnswered_whileAComplementaryOneStillRuns() {
        val toClient = LinkedBlockingQueue<String>()
        val app = newApp(toClient)
        work.start()
        val counted = CompletableDeferred<String>()
        val complementary = CompletableDeferred<String>()

        app.loader.load.start { counted.await() }
        app.loader.extra.start { complementary.await() }
        hello(app)
        assertEquals(true, pendingOf(assertNotNull(toClient.poll(2, TimeUnit.SECONDS))))
        keepAlive(app, 1.0)
        assertNotNull(toClient.poll(2, TimeUnit.SECONDS))

        counted.complete("done")
        val settled = assertNotNull(toClient.poll(2, TimeUnit.SECONDS), "the flush that says nothing more is coming")
        assertEquals(false, pendingOf(settled), settled)
        complementary.complete("done")
    }

    @Test
    fun aKeepAlive_isNotHeld_whileALoadIsOnItsWay() {
        val toClient = LinkedBlockingQueue<String>()
        val app = newApp(toClient)
        app.remote.updateHistory()
        val answer = CompletableDeferred<String>()
        hello(app)
        assertNotNull(toClient.poll(2, TimeUnit.SECONDS))
        // the first message after the handshake: the session goes where the client is
        keepAlive(app, 1.0)
        assertNotNull(toClient.poll(2, TimeUnit.SECONDS))

        app.loader.load.start { answer.await() }
        keepAlive(app, 2.0)
        val keepAlive = assertNotNull(toClient.poll(2, TimeUnit.SECONDS))
        assertEquals(true, pendingOf(keepAlive), keepAlive)
        assertNull(uriOf(keepAlive), "without the address, a client draws it at once: $keepAlive")
        answer.complete("done")
    }

    @Test
    fun theAddressGoes_afterItIsPublished_andAfterAHandshake_notInAKeepAlive() {
        val toClient = LinkedBlockingQueue<String>()
        val app = newApp(toClient)
        app.remote.updateHistory()

        hello(app)
        assertNull(uriOf(assertNotNull(toClient.poll(2, TimeUnit.SECONDS))), "the handshake's answer: no session started yet")
        // the first message after the handshake: the session goes where the client is, and says so
        keepAlive(app, 1.0)
        val address = assertNotNull(uriOf(assertNotNull(toClient.poll(2, TimeUnit.SECONDS))), "the first message's answer")

        keepAlive(app, 2.0)
        val keepAlive = assertNotNull(toClient.poll(2, TimeUnit.SECONDS))
        assertNull(uriOf(keepAlive), "nothing the user did: $keepAlive")

        app.remote.updateHistory()
        keepAlive(app, 3.0)
        assertEquals(address, uriOf(assertNotNull(toClient.poll(2, TimeUnit.SECONDS))), "published again, the same address goes again")

        reconnect(app, toClient)
        hello(app)
        assertEquals(address, uriOf(assertNotNull(toClient.poll(2, TimeUnit.SECONDS))), "a new connection is told it")
    }
}
