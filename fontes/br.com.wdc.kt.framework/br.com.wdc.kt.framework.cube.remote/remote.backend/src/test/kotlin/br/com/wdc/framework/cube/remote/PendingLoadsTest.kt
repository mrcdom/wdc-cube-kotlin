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

    private class LoadingApplication(id: String) : CubeApplication(emptyList()), RemoteApplication {
        class PageScope : Scope()

        val page = PageScope()

        override val remote = RemoteApplicationSupport(id, this, mapOf(PageScope::class to "0123456789ab"), content = page)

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
            remote.release()
            super.release()
        }
    }

    private class Loader(app: LoadingApplication) : AbstractCubePresenter<LoadingApplication, EmptyScope>(app, EmptyScope()) {
        val load = delivery<String> {}
    }

    private val registry = RemoteApplicationRegistry(::LoadingApplication)
    private val apps = ArrayList<LoadingApplication>()

    @AfterTest
    fun stop() {
        registry.stopFlushing()
        apps.forEach { it.release() }
    }

    private fun newApp(id: String, toClient: LinkedBlockingQueue<String>) =
        (registry.getOrCreate(id, emptyMap()) as LoadingApplication).also {
            apps += it
            it.remote.wsSession = object : WebSocketConnection {
                override fun sendText(text: String) {
                    toClient += text
                }
            }
        }

    private fun hello(app: LoadingApplication) = app.remote.sendResponse(
        mapOf("requestId" to 0.0, "ping" to true, "protocol" to RemoteProtocol.VERSION, "clientKey" to newClientKey()),
    )

    private fun newClientKey(): String {
        val pair = java.security.KeyPairGenerator.getInstance("EC")
            .apply { initialize(java.security.spec.ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        return java.util.Base64.getEncoder().encodeToString(pair.public.encoded)
    }

    private fun pendingOf(message: String) = JsonParser.parseString(message).asJsonObject["pending"]?.asBoolean

    @Test
    fun aMessageSent_whileALoadIsOnItsWay_saysMoreIsComing_andTheFlushAfterItSaysNothingIs() {
        val toClient = LinkedBlockingQueue<String>()
        val app = newApp("pending-loads", toClient)
        registry.startFlushing()
        val answer = CompletableDeferred<String>()

        app.loader.load.start { answer.await() }
        hello(app)

        val first = assertNotNull(toClient.poll(2, TimeUnit.SECONDS))
        assertEquals(true, pendingOf(first), first)

        answer.complete("done")
        val settled = assertNotNull(toClient.poll(2, TimeUnit.SECONDS), "the flush that says nothing more is coming")
        assertEquals(false, pendingOf(settled), settled)
        assertNull(toClient.poll(300, TimeUnit.MILLISECONDS), "nothing more")
    }

    @Test
    fun withNoLoadOnItsWay_aMessageSaysNothingOfIt() {
        val toClient = LinkedBlockingQueue<String>()
        val app = newApp("no-pending-loads", toClient)

        hello(app)

        val first = assertNotNull(toClient.poll(2, TimeUnit.SECONDS))
        assertNull(pendingOf(first), first)
    }
}
