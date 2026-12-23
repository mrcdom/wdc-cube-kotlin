package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicIntegerArray
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The browser view's keep-alive (its event 2): a request, answered like any other. */
private const val KEEP_ALIVE = "${RemoteBrowserPresenter.BROWSER_VSID}:2"

/** The registry's flush: what changed outside a client message goes out, one busy session holding back no other. */
class FlushTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    private val registry = RemoteApplicationRegistry(TEST_SECURITY, ::TestRemoteApplication)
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
            "protocol" to RemoteProtocol.VERSION,
            "clientKey" to newClientKey(),
        ),
    )
        .also {
            // the first message after the handshake: it starts the session, with what the client kept
            app.remote.sendResponse(mapOf("requestId" to 0.5, "event" to listOf("7b32e816a191:0:2"), "storage" to emptyMap<String, Any>()))
        }

    private fun newClientKey(): String {
        val pair = java.security.KeyPairGenerator.getInstance("EC")
            .apply { initialize(java.security.spec.ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        return java.util.Base64.getEncoder().encodeToString(pair.public.encoded)
    }

    @Test
    fun aSessionBusyWithAMessage_doesNotHoldBackTheFlushOfTheOthers() {
        val toB = LinkedBlockingQueue<String>()
        val b = newApp("flush-b", object : WebSocketConnection {
            override fun close(code: Int, reason: String) {}
            override fun sendText(text: String) {
                toB += text
            }
        })
        hello(b)
        toB.clear()

        // the session A is busy with a message: its answer waits on a socket that does not take it
        val busy = CountDownLatch(1)
        val a = newApp("flush-a", object : WebSocketConnection {
            override fun close(code: Int, reason: String) {}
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

    @Test
    fun aChangeMadeByAnActionNoMessageStarted_goesAtOnce_andThePresentersCodeWaitsForTheAction() {
        val toA = LinkedBlockingQueue<String>()
        val a = newApp("flush-after-action", object : WebSocketConnection {
            override fun close(code: Int, reason: String) {}
            override fun sendText(text: String) {
                toA += text
            }
        })
        hello(a)
        toA.clear()
        val running = AtomicBoolean(false)
        val besideAnAction = AtomicBoolean(false)
        val computedAfter = CountDownLatch(1)
        a.onCommitComputedState = {
            if (running.get()) {
                besideAnAction.set(true)
            } else if (computedAfter.count > 0) {
                // a derived field that changes: it goes in the write that computed it
                a.page.changed()
                computedAfter.countDown()
            }
        }
        // an action of the application that no message started (a load's answer, say), that tells its status
        val changed = CountDownLatch(1)
        val action = thread(isDaemon = true) {
            kotlinx.coroutines.runBlocking {
                a.runAction {
                    running.set(true)
                    a.page.changed()
                    changed.countDown()
                    release.await()
                    running.set(false)
                }
            }
        }
        assertTrue(changed.await(5, TimeUnit.SECONDS))

        registry.startFlushing()
        val flushed = assertNotNull(toA.poll(2, TimeUnit.SECONDS), "the change goes while the action still runs")
        assertTrue("0123456789ab:1" in flushed, flushed)
        assertTrue(running.get())
        toA.clear()

        release.countDown()
        action.join(5_000)
        assertTrue(computedAfter.await(5, TimeUnit.SECONDS), "the derived fields are computed once the action ended")
        val computed = assertNotNull(toA.poll(2, TimeUnit.SECONDS), "what they changed goes to the client")
        assertTrue("0123456789ab:1" in computed, computed)
        assertTrue(!besideAnAction.get(), "the presenters' code never ran beside the action")
    }

    @Test
    fun aChangeMadeWhileItsSessionWasBusy_goesOutOnceTheSessionIsFree() {
        val toA = LinkedBlockingQueue<String>()
        val busy = CountDownLatch(1)
        val firstAnswer = AtomicBoolean(true)
        // the socket does not take the first answer until told to
        val a = newApp("flush-later", object : WebSocketConnection {
            override fun close(code: Int, reason: String) {}
            override fun sendText(text: String) {
                if (firstAnswer.compareAndSet(true, false)) {
                    busy.countDown()
                    release.await()
                }
                toA += text
            }
        })
        val answering = thread(isDaemon = true) { hello(a) }
        assertTrue(busy.await(5, TimeUnit.SECONDS))

        registry.startFlushing()
        // the flush finds the session busy, more than once
        a.page.changed()
        Thread.sleep(200)

        release.countDown()
        answering.join(5_000)
        assertNotNull(toA.poll(2, TimeUnit.SECONDS), "the answer the socket held")
        val flushed = assertNotNull(toA.poll(2, TimeUnit.SECONDS), "the change did not wait for another one")
        assertTrue("0123456789ab:1" in flushed, flushed)
    }

    @Test
    fun aChangeMadeWhileOtherSessionsAreFlushed_isNotLost() {
        // each session's client counts what it gets; each change waits for its own flush before the next one
        val flushes = AtomicIntegerArray(4)
        val sessions = List(4) { i ->
            newApp("sweep-$i", object : WebSocketConnection {
                override fun close(code: Int, reason: String) {}
                override fun sendText(text: String) {
                    flushes.incrementAndGet(i)
                }
            }).also(::hello)
        }
        val done = AtomicBoolean(false)
        val sweeping = thread(isDaemon = true) { while (!done.get()) registry.sweep() }
        val lost = CopyOnWriteArrayList<String>()

        val changing = sessions.mapIndexed { i, session ->
            thread(isDaemon = true) {
                repeat(20_000) { round ->
                    val before = flushes.get(i)
                    session.page.changed()
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                    while (flushes.get(i) == before) {
                        if (System.nanoTime() > deadline) {
                            lost += "session $i, change $round"
                            return@thread
                        }
                        Thread.onSpinWait()
                    }
                }
            }
        }
        changing.forEach { it.join(60_000) }
        done.set(true)
        sweeping.join(5_000)

        assertEquals(emptyList<String>(), lost.toList(), "a change that was marked is flushed")
    }

    @Test
    fun afterAFlush_theSessionStillAnswersItsClient() {
        val toA = LinkedBlockingQueue<String>()
        val a = newApp("flush-then-message", object : WebSocketConnection {
            override fun close(code: Int, reason: String) {}
            override fun sendText(text: String) {
                toA += text
            }
        })
        hello(a)
        toA.clear()

        registry.startFlushing()
        a.page.changed()
        assertNotNull(toA.poll(2, TimeUnit.SECONDS), "the change went out in a flush")

        // the flush is over: a message of the client is not kept waiting for it
        val answering = thread(isDaemon = true) { a.remote.sendResponse(mapOf("requestId" to 1.0, "event" to listOf(KEEP_ALIVE))) }
        answering.join(5_000)
        val answer = assertNotNull(toA.poll(2, TimeUnit.SECONDS), "the client's message was answered")
        assertTrue("\"requestId\":1" in answer, answer)
    }
}
