package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertNotNull

/** The registry's flush: what changed outside a client message goes out, one busy session holding back no other. */
class FlushTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    private val registry = RemoteApplicationRegistry(::TestRemoteApplication)
    private val apps = ArrayList<TestRemoteApplication>()
    private val release = CountDownLatch(1)

    @AfterTest
    fun stop() {
        release.countDown()
        registry.stopFlushing()
        apps.forEach { it.release() }
    }

    private fun newApp(id: String, socket: WebSocketConnection) =
        (registry.getOrCreate(id, emptyMap()) as TestRemoteApplication).also {
            apps += it
            it.remote.wsSession = socket
        }

    private fun hello(app: TestRemoteApplication) = app.remote.sendResponse(
        mapOf(
            "requestId" to 0.0,
            "ping" to true,
            "protocol" to RemoteProtocol.VERSION,
            "clientKey" to newClientKey(),
        ),
    )

    private fun newClientKey(): String {
        val pair = java.security.KeyPairGenerator.getInstance("EC")
            .apply { initialize(java.security.spec.ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        return java.util.Base64.getEncoder().encodeToString(pair.public.encoded)
    }

    @Test
    fun aSessionBusyWithAMessage_doesNotHoldBackTheFlushOfTheOthers() {
        val toB = LinkedBlockingQueue<String>()
        val b = newApp("flush-b", object : WebSocketConnection {
            override fun sendText(text: String) {
                toB += text
            }
        })
        hello(b)
        toB.clear()

        // the session A is busy with a message: its answer waits on a socket that does not take it
        val busy = CountDownLatch(1)
        val a = newApp("flush-a", object : WebSocketConnection {
            override fun sendText(text: String) {
                busy.countDown()
                release.await()
            }
        })
        thread(isDaemon = true) { hello(a) }
        busy.await(5, TimeUnit.SECONDS)

        registry.startFlushing()
        // a change in A outside a message: the flush tries A, which is busy
        a.page.changed()
        Thread.sleep(200)

        // and a change in B still goes out
        b.page.changed()
        assertNotNull(toB.poll(2, TimeUnit.SECONDS), "B's change went out while A was busy")
    }
}
