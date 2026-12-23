package br.com.wdc.framework.cube.remote.javalin

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.net.TrustedProxies
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.cube.CubeApplication
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.Scope
import br.com.wdc.framework.cube.remote.RemoteDispatcher
import br.com.wdc.framework.cube.remote.RemoteApplication
import br.com.wdc.framework.cube.remote.RemoteApplicationRegistry
import br.com.wdc.framework.cube.remote.RemoteApplicationSupport
import io.javalin.Javalin
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.nio.channels.ClosedChannelException
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.concurrent.CompletionStage
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The WebSocket route with real sockets: what a client gets wrong, and a client that reconnects. */
class DispatcherControllerTest {

    init {
        JsonOutputFactory.installCommon()
        JsonInputFactory.installCommon()
    }

    /** A session that outlives its connection, as a signed-in user's does — or does not, as a visitor's. */
    private class TestApplication(
        id: String,
        private val outlivesItsConnection: Boolean,
        private val failsToStart: Boolean = false,
        private val startFailureCause: Throwable? = null,
    ) :
        CubeApplication(listOf(TEST_ROOT)), RemoteApplication, RootStep {
        class PageScope : Scope() {
            companion object {
                const val CLASS_ID = "0123456789ab"
            }
        }

        override val remote = RemoteApplicationSupport(id, this, content = PageScope(), security = TEST_SECURITY)
        val alerts = CopyOnWriteArrayList<String>()

        override fun keepsSessionWithoutConnection() = outlivesItsConnection

        override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
            alerts += message
        }

        override fun updateHistory() = remote.updateHistory()

        override suspend fun atTheRoot(initialization: Boolean) {
            if (failsToStart) throw IllegalStateException("nowhere to go", startFailureCause)
        }

        override fun release() {
            remote.release()
            super.release()
        }
    }

    /** Whether the sessions made from now on outlive their connection. */
    private var outlivesItsConnection = true

    /** Whether the sessions made from now on fail their first navigation. */
    private var failsToStart = false

    /** What the start of the sessions made from now on fails from, when they fail to start. */
    private var startFailureCause: Throwable? = null

    /** Runs when a session is about to be made: a test holds the making back with it. */
    private var beforeMaking: () -> Unit = {}

    private val registry = RemoteApplicationRegistry(TEST_SECURITY) { id ->
        beforeMaking()
        TestApplication(
            id = id,
            outlivesItsConnection = outlivesItsConnection,
            failsToStart = failsToStart,
            startFailureCause = startFailureCause,
        )
    }
    // the test's own address is the proxy's: a socket that brings X-Real-IP tells the client's
    private val server: Javalin = Javalin.create { config ->
        DispatcherController.configure(config, registry, "ctx", trustedProxies = TrustedProxies(listOf("127.0.0.1")))
    }.start("127.0.0.1", 0)
    private val sessionId = TEST_SECURITY.newSessionId()

    @AfterTest
    fun stop() {
        registry.get(sessionId)?.release()
        server.stop()
    }

    /** A client's socket: what the host sent it, in order. */
    private inner class Client(
        route: String = "/dispatcher",
        headers: Map<String, String> = emptyMap(),
        port: Int = server.port(),
    ) : WebSocket.Listener {
        val received = LinkedBlockingQueue<String>()

        /** The code the host closed this socket with. */
        val closed = LinkedBlockingQueue<Int>()
        private val text = StringBuilder()
        val socket: WebSocket = HttpClient.newHttpClient().newWebSocketBuilder()
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .buildAsync(URI("ws://127.0.0.1:$port$route/$sessionId"), this).get(5, TimeUnit.SECONDS)

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            text.append(data)
            if (last) {
                received += text.toString()
                text.setLength(0)
            }
            webSocket.request(1)
            return null
        }

        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
            closed += statusCode
            return null
        }

        fun send(message: String) {
            socket.sendText(message, true).get(5, TimeUnit.SECONDS)
        }

        fun hello(requestId: Int = -1) {
            val key = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            val clientKey = Base64.getEncoder().encodeToString(key.public.encoded)
            send("""{"requestId":$requestId,"clientKey":"$clientKey","protocol":2}""")
        }

        fun next(): String? = received.poll(5, TimeUnit.SECONDS)

        /**
         * The handshake and the first message after it, which makes the session (with an empty storage): the answer to
         * the second.
         */
        fun start(): String {
            hello()
            assertTrue("serverKey" in assertNotNull(next()))
            send("""{"requestId":0,"event":["7b32e816a191:0:2"],"storage":{}}""")
            return assertNotNull(next())
        }

        fun close() {
            try {
                socket.sendClose(WebSocket.NORMAL_CLOSURE, "").get(5, TimeUnit.SECONDS)
            } catch (e: ExecutionException) {
                // the host closed it first
                if (e.cause !is IOException) throw e
            }
        }
    }

    private fun app() = registry.get(sessionId) as TestApplication?

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            assertTrue(System.currentTimeMillis() < deadline, what)
            Thread.sleep(20)
        }
    }

    @Test
    fun aClientUnderAContext_isServedAsOneAtTheRoot() {
        // as in the Java framework: the socket also answers under each context it is given
        val client = Client(route = "/ctx/dispatcher")
        assertTrue(""""requestId":0""" in client.start())
        assertNotNull(app(), "the session is made")
        client.close()
    }

    @Test
    fun theClientAddress_isTheOneTheProxyTells_notTheOneTheClientChose() {
        // with no X-Real-IP, the socket's address: X-Forwarded-For is what the client wrote, to which a proxy only appends
        val direct = Client(headers = mapOf("X-Forwarded-For" to "203.0.113.9"))
        direct.start()
        // the connection's own reading (the session's fallback is the same address)
        assertEquals("127.0.0.1", app()!!.remote.wsSession?.clientIp)
        assertEquals("127.0.0.1", app()!!.remote.clientIp)
        direct.close()
        waitUntil("the first socket is let go of") { app()?.remote?.wsSession == null }

        // through a proxy, which overwrites X-Real-IP with the address that connected to it
        val proxied = Client(headers = mapOf("X-Forwarded-For" to "203.0.113.9, 198.51.100.7", "X-Real-IP" to "198.51.100.7"))
        proxied.start()
        assertEquals("198.51.100.7", app()!!.remote.clientIp)
        proxied.close()
    }

    @Test
    fun theXRealIpOfASocketFromNoTrustedProxy_isWhatTheClientSent_andIsNotBelieved() {
        val untrusting = Javalin.create { config -> DispatcherController.configure(config, registry) }.start("127.0.0.1", 0)
        try {
            val client = Client(headers = mapOf("X-Real-IP" to "198.51.100.7"), port = untrusting.port())
            client.start()
            assertEquals("127.0.0.1", app()!!.remote.clientIp)
            client.close()
        } finally {
            untrusting.stop()
        }
    }

    @Test
    fun whatIsNoMessageOfTheProtocol_isDiscarded_withNoAlert_andTheSessionGoesOn() {
        val client = Client()
        client.hello()
        assertTrue("serverKey" in assertNotNull(client.next()))

        for (hostile in listOf(
            "this is not JSON",
            "null",
            "[1,2]",
            "42",
            """{"requestId":1e20,"event":["7b32e816a191:0:2"]}""",
            """{"requestId":1,"event":"7b32e816a191:0:2"}""",
            """{"requestId":"1"}""",
        )) client.send(hostile)

        // the next request runs, and is the first the host answers since the handshake
        client.send("""{"requestId":0,"event":["7b32e816a191:0:2"]}""")
        val answer = assertNotNull(client.next())
        assertTrue(""""requestId":0""" in answer, answer)
        assertNull(client.received.poll(200, TimeUnit.MILLISECONDS), "nothing else was answered")
        assertEquals(emptyList<String>(), app()!!.alerts.toList(), "no failure of the host, nothing the user did")
        client.close()
    }

    @Test
    fun aClientThatReconnects_keepsItsSession_andTheLateCloseOfTheOldSocketDoesNotTakeItsNewOne() {
        val first = Client()
        first.start()
        val session = assertNotNull(app())
        val heard = CopyOnWriteArrayList<String>()
        registry.onCreated { heard += it }.let { listening ->
            try {
                // the client connects again before the old socket's close reaches the host
                val second = Client()
                second.hello(requestId = -1)
                assertTrue("serverKey" in assertNotNull(second.next()))
                val attached = session.remote.wsSession
                first.close()
                Thread.sleep(300)

                assertSame(session, app(), "the same session")
                assertSame(attached, session.remote.wsSession, "still on the newer socket")
                assertEquals(listOf(sessionId), heard.toList(), "its client is here again: told once")

                // a message of the new socket is answered on it
                second.send("""{"requestId":0,"event":["7b32e816a191:0:2"]}""")
                assertTrue(""""requestId":0""" in assertNotNull(second.next()))

                // and when that one closes, the session waits for the next, with no connection
                second.close()
                waitUntil("the connection is let go of") { session.remote.wsSession == null }
                assertSame(session, app())
                    } finally {
                listening.remove()
            }
        }
        assertEquals(emptyList<String>(), session.alerts.toList(), "a client that goes away is no failure")
    }

    @Test
    fun aSocketThatConnectsAndGoesAwayBeforeItsHandshake_leavesNoDeadConnectionAttached() {
        val first = Client()
        first.start()
        val session = assertNotNull(app())

        // a second socket takes the session's place and closes without a word; the first one's close comes after
        val second = Client()
        waitUntil("the replaced connection is let go of") { session.remote.wsSession == null }
        second.close()
        first.close()
        Thread.sleep(300)
        assertNull(session.remote.wsSession, "nothing attached: the session can expire")
        assertSame(session, app(), "and it waits for its client, as a signed-in user's does")

        // the client comes back, and gets every view in the answer to its handshake
        val third = Client()
        third.hello(requestId = 0)
        val answer = assertNotNull(third.next())
        assertTrue("serverKey" in answer && "0123456789ab:1" in answer, answer)
        third.close()
    }

    @Test
    fun aSessionThatFailsToStart_closesItsSocket_andTheNextConnectionMakesIt() {
        failsToStart = true
        val client = Client()
        client.hello()
        assertNotNull(client.next())

        client.send("""{"requestId":0,"event":["7b32e816a191:0:2"],"storage":{}}""")

        // its page connects again, with the same id, instead of being refused as an outdated client by the next
        // keep-alive
        assertEquals(1011, client.closed.poll(5, TimeUnit.SECONDS))
        assertNull(app())

        failsToStart = false
        val again = Client()
        again.hello()
        assertNotNull(again.next())
        again.send("""{"requestId":0,"event":["7b32e816a191:0:2"],"storage":{}}""")
        assertNotNull(again.next(), "the session is made")
        assertNotNull(app())
        assertNull(again.closed.poll(200, TimeUnit.MILLISECONDS), "and its connection stays")
    }

    @Test
    fun aSessionThatFailsToStart_fromASocketOfTheServersOwn_closesItsSocketToo() {
        // a database down: the failure comes from a socket, but not the client's
        failsToStart = true
        startFailureCause = java.net.ConnectException("Connection refused")
        val client = Client()
        client.hello()
        assertNotNull(client.next())

        client.send("""{"requestId":0,"event":["7b32e816a191:0:2"],"storage":{}}""")

        assertEquals(1011, client.closed.poll(5, TimeUnit.SECONDS))
        assertNull(app())
    }

    @Test
    fun aSessionWhoseApplicationCannotBeMade_closesItsSocket() {
        var fails = true
        beforeMaking = { if (fails) throw IllegalStateException("cannot be made") }
        val client = Client()
        client.hello()
        assertTrue("serverKey" in assertNotNull(client.next()), "the handshake is answered before any session")
        client.send("""{"requestId":0,"event":["7b32e816a191:0:2"],"storage":{}}""")

        assertEquals(1011, client.closed.poll(5, TimeUnit.SECONDS))
        assertNull(app())

        fails = false
        val again = Client()
        again.start()
        assertNotNull(app(), "the next connection makes it")
    }

    @Test
    fun aConnectionAnotherOneTakesTheSessionFrom_isClosed_andToldSo() {
        val first = Client()
        first.hello()
        assertNotNull(first.next())

        // another page with the same session id (a duplicated tab), or the same one connecting again
        val second = Client()
        second.hello()
        assertNotNull(second.next())

        assertEquals(4004, first.closed.poll(5, TimeUnit.SECONDS), "the page it was taken from stops, instead of going unheard")
        assertNull(second.closed.poll(200, TimeUnit.MILLISECONDS))
        second.close()
    }

    @Test
    fun aHandshakeStillRunningWhenAnotherSocketTakesItsPlace_leavesNoSessionThatNeverExpires() {
        // the first message after the first socket's handshake makes the session, and is held there
        val making = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        beforeMaking = {
            making.countDown()
            goOn.await(5, TimeUnit.SECONDS)
        }
        val first = Client()
        first.hello()
        assertNotNull(first.next())
        first.send("""{"requestId":0,"event":["7b32e816a191:0:2"],"storage":{}}""")
        assertTrue(making.await(5, TimeUnit.SECONDS))

        // meanwhile a second socket takes the session's place: the first one is closed
        val second = Client()
        assertEquals(4004, first.closed.poll(5, TimeUnit.SECONDS))

        // the making goes on, and leaves the session with no connection: the first socket is no longer the session's;
        // then the second socket goes away too
        goOn.countDown()
        waitUntil("the session is made") { app() != null }
        assertNull(app()!!.remote.wsSession, "the replaced socket is not attached")
        second.close()

        // no close will ever let go of that connection: the session expires all the same, as one with none does
        waitUntil("the session is released once past its life") {
            registry.removeExpireds(now = Long.MAX_VALUE)
            app() == null
        }
    }

    @Test
    fun aMessageBeforeAnyHandshake_isRefused_andMakesNoSession() {
        outlivesItsConnection = false
        val client = Client()

        client.send("""{"requestId":0,"event":["7b32e816a191:0:-1"],"7b32e816a191:0":{"p.path":"anywhere"},"path":"anywhere"}""")

        val answer = assertNotNull(client.next())
        assertTrue(""""error":"unsupported-protocol"""" in answer && """"protocols":[2]""" in answer, answer)
        assertEquals(4002, client.closed.poll(5, TimeUnit.SECONDS), "a client the host cannot talk to is closed")
        assertNull(app(), "a connection that has not said who it is makes no session")

        // a handshake and the message after it do, and the session goes a moment after the socket
        val next = Client()
        next.start()
        val session = assertNotNull(app())
        next.close()
        waitForTheGrace(session)
        registry.removeExpireds(pastTheGrace())
        assertNull(app())
    }

    @Test
    fun aHandshakeOfAVersionTheHostDoesNotSpeak_isRefused_andItsSocketClosed() {
        val client = Client()
        val key = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        client.send("""{"requestId":-1,"clientKey":"${Base64.getEncoder().encodeToString(key.public.encoded)}","protocol":1}""")

        val answer = assertNotNull(client.next())
        assertTrue(""""error":"unsupported-protocol"""" in answer && """"protocols":[2]""" in answer, answer)
        assertEquals(4002, client.closed.poll(5, TimeUnit.SECONDS), "the page is out of date: it is not left waiting")
    }

    @Test
    fun aHandshakeWithAKeyTheHostCannotRead_closesItsSocket_asOfASessionToTakeAnew() {
        val client = Client()
        client.send("""{"requestId":-1,"clientKey":"bm90IGEga2V5","protocol":2}""")

        assertEquals(4001, client.closed.poll(5, TimeUnit.SECONDS), "the page takes a new session")
        assertTrue(client.received.none { "serverKey" in it }, "no key is agreed on: ${client.received}")
        assertEquals(false, app()?.remote?.dataSecurity?.ready ?: false, "and none is kept to cipher with")
    }

    @Test
    fun aSocketOfAnIdTheHostDidNotSign_isClosed() {
        val forged = HttpClient.newHttpClient().newWebSocketBuilder()
        val closed = LinkedBlockingQueue<Int>()
        forged.buildAsync(URI("ws://127.0.0.1:${server.port()}/dispatcher/forged-id"), object : WebSocket.Listener {
            override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
                closed += statusCode
                return null
            }
        }).get(5, TimeUnit.SECONDS)
        assertEquals(4001, closed.poll(5, TimeUnit.SECONDS))
    }

    /** A moment past the wait of a session that does not outlive its connection. */
    private fun pastTheGrace() = System.currentTimeMillis() + RemoteApplicationSupport.GRACE_AFTER_DROP.inWholeMilliseconds + 1_000

    /** Waits for the close of a socket to reach the session: its life is cut to the wait for its client. */
    private fun waitForTheGrace(session: RemoteApplication) =
        waitUntil("the session waits for its client") { session.remote.isExpired(pastTheGrace()) }

    @Test
    fun aSessionThatDoesNotOutliveItsConnection_waitsAMomentForItsClient_andIsReleasedPastIt() {
        outlivesItsConnection = false
        val client = Client()
        client.start()
        val session = assertNotNull(app())

        client.close()
        waitForTheGrace(session)
        assertSame(session, app(), "kept while its client may come back")

        registry.removeExpireds(pastTheGrace())
        assertNull(app())
        assertTrue(session.remote.browserView.released)
    }

    @Test
    fun aSessionThatDoesNotOutliveItsConnection_isTheOneItsClientFinds_whenItComesBackInTime() {
        outlivesItsConnection = false
        val client = Client()
        client.start()
        val session = assertNotNull(app())
        client.close()
        waitForTheGrace(session)

        // the network came back: the client connects again, and the cleanup that follows keeps the session
        val again = Client()
        again.hello(requestId = 0)
        assertTrue("serverKey" in assertNotNull(again.next()))
        registry.removeExpireds(System.currentTimeMillis() + 1_000)
        assertSame(session, app())
        again.close()
    }

    @Test
    fun eachMessageHandled_isToldToTheRegistry_withHowLongItTook_andThatItDidNotFail() {
        val told = CopyOnWriteArrayList<Pair<Long, Boolean>>()
        registry.onMessage { nanos, failed -> told += nanos to failed }.let { listening ->
            try {
                val client = Client()
                client.hello()
                assertNotNull(client.next())
                client.send("""{"requestId":0,"event":["7b32e816a191:0:2"]}""")
                assertNotNull(client.next())
                // told after the answer went out
                waitUntil("both messages were told") { told.size == 2 }

                for ((nanos, failed) in told) {
                    assertTrue(nanos in 0..TimeUnit.SECONDS.toNanos(5), "took $nanos ns")
                    assertTrue(!failed)
                }
                client.close()
                    } finally {
                listening.remove()
            }
        }
    }

    @Test
    fun aFailureOfTheSocketItself_isToldApartFromOneOfTheSession() {
        // the client went away: routine, and its user gets no alert once back
        assertTrue(RemoteDispatcher.isDisconnection(IOException("Broken pipe")))
        assertTrue(RemoteDispatcher.isDisconnection(RuntimeException("writing", ClosedChannelException())))
        assertTrue(RemoteDispatcher.isDisconnection(IOException("Sending response", IOException("Connection reset"))))

        // what failed while the session answered comes wrapped in an IOException that is not the socket's
        assertTrue(!RemoteDispatcher.isDisconnection(IOException("Sending response", IllegalStateException("the application's own"))))
        assertTrue(!RemoteDispatcher.isDisconnection(IllegalStateException("the application's own")))
        assertTrue(!RemoteDispatcher.isDisconnection(null))
    }
}
