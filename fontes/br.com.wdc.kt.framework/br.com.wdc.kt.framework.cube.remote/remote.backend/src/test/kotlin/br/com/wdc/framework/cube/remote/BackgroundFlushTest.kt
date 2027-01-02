package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.commons.util.Defer
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The background flush, run by the test on a registry started with a scheduler that runs nothing. */
class BackgroundFlushTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    private val registry = RemoteHosting(TEST_SECURITY) { _, id -> TestRemoteApplication(id) }.registry()
    private var app: TestRemoteApplication? = null

    @AfterTest
    fun release() {
        app?.release()
    }

    /** A session the host has, greeted by its client, whose socket keeps in [log] what it is sent after that. */
    private fun newApp(log: MutableList<String>): TestRemoteApplication {
        val client = TestClient(registry, dispatcher = RemoteDispatcher(registry))
        val app = client.makeSession() as TestRemoteApplication
        this.app = app
        client.open(object : WebSocketConnection {
            override fun close(code: Int, reason: String) {}
            override fun sendText(text: String) {
                log += text
            }
        })
        client.hello()
        // the first message after the handshake: it starts the session, with what the client kept
        client.send(mapOf("requestId" to 1.0, "event" to listOf("7b32e816a191:0:2"), "storage" to emptyMap<String, Any>()))
        log.clear()
        return app
    }

    /** A stop empties the queue: a later start flushes no session of before, but takes it again at its next change. */
    @Test
    fun aStop_emptiesTheQueue_andASessionIsQueuedAgainAfterIt() {
        val log = CopyOnWriteArrayList<String>()
        val app = newApp(log)
        val first = Defer()
        registry.init(RemoteApplicationRegistryTest.CountingScheduler(), first)
        app.page.changed()

        first.run()

        registry.init(RemoteApplicationRegistryTest.CountingScheduler(), Defer())
        registry.sweep()
        assertEquals(listOf(), log.toList(), "nothing of the stopped start")
        app.page.changed()
        registry.sweep()
        assertEquals(1, log.size, "$log")
        assertTrue("${TestRemoteApplication.PageScope.CLASS_ID}:1" in log.single(), log.single())
    }
}
