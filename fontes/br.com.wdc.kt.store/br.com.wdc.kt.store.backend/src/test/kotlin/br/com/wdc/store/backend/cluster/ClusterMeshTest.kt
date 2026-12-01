package br.com.wdc.store.backend.cluster

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.log.Slf4jLogFactory
import io.javalin.Javalin
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The instances' mesh, with real servers on free ports: they find each other from one list (each in it), tell each
 * other, refuse an instance with another key, and catch up a peer that comes back.
 */
class ClusterMeshTest {

    init {
        Log.setFactory(Slf4jLogFactory())
    }

    private class Node(val mesh: ClusterMesh, val server: Javalin) {
        val received = CopyOnWriteArrayList<String>()
        val missed = AtomicInteger()
        val address: String get() = "ws://127.0.0.1:${server.port()}"

        init {
            mesh.on("test") { received += it }
            mesh.onMissed { missed.incrementAndGet() }
        }

        fun stop() {
            mesh.close()
            server.stop()
        }
    }

    private val nodes = ArrayList<Node>()

    private companion object {
        val FAST = ClusterMesh.Timing(
            firstRetry = Duration.ofMillis(100),
            maxRetry = Duration.ofMillis(500),
            ping = Duration.ofMillis(500),
            handshake = Duration.ofMillis(600),
        )
    }

    @AfterTest
    fun stopAll() = nodes.forEach { it.stop() }

    private fun node(key: ByteArray = ClusterKey.from("secret"), port: Int = 0): Node {
        // short retries and pings: a slow machine must not outlast the waits below
        val mesh = ClusterMesh(key, timing = FAST)
        val server = Javalin.create { mesh.configure(it) }.start("127.0.0.1", port)
        return Node(mesh, server).also { nodes += it }
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < until) {
            if (condition()) return
            Thread.sleep(50)
        }
        fail("timed out waiting: $what")
    }

    @Test
    fun twoInstances_fromOneList_tellEachOther() {
        val a = node()
        val b = node()
        val peers = listOf(a.address, b.address)
        a.mesh.start(peers)
        b.mesh.start(peers)

        waitFor("both connected") { a.mesh.readyLinks == 1 && b.mesh.readyLinks == 1 }
        assertEquals(setOf(b.mesh.nodeId), a.mesh.connectedPeers, "only the other one, not itself")
        assertEquals(setOf(a.mesh.nodeId), b.mesh.connectedPeers)

        a.mesh.publish("test", "from-a")
        b.mesh.publish("test", "from-b")
        b.mesh.publish("other", "not-listened")

        waitFor("both received") { "from-a" in b.received && "from-b" in a.received }
        assertEquals(listOf("from-a"), b.received)
        assertEquals(listOf("from-b"), a.received, "nobody hears its own messages")
    }

    @Test
    fun anInstanceWithAnotherKey_isRefused_bothWays() {
        val a = node()
        val stranger = node(key = ClusterKey.from("another secret"))
        a.mesh.start(listOf(stranger.address))
        stranger.mesh.start(listOf(a.address))

        Thread.sleep(1500)
        assertEquals(0, a.mesh.readyLinks)
        assertEquals(0, stranger.mesh.readyLinks)
        assertEquals(emptySet(), a.mesh.connectedPeers)
        assertEquals(emptySet(), stranger.mesh.connectedPeers)

        stranger.mesh.publish("test", "intruder")
        Thread.sleep(300)
        assertEquals(emptyList(), a.received)
    }

    @Test
    fun aPeerThatComesBack_isConnectedAgain_andTakesItAsMissed() {
        val a = node()
        val b = node()
        val port = b.server.port()
        a.mesh.start(listOf(b.address))
        waitFor("a connected to b") { a.mesh.readyLinks == 1 }
        assertEquals(1, b.missed.get(), "a new connection: b may have missed what a sent before")

        b.stop()
        nodes -= b
        waitFor("a saw b go") { a.mesh.readyLinks == 0 }
        a.mesh.publish("test", "while-b-was-down")

        val b2 = node(port = port)
        waitFor("a connected to b again") { a.mesh.readyLinks == 1 }
        assertEquals(1, b2.missed.get())

        a.mesh.publish("test", "after")
        waitFor("b received") { "after" in b2.received }
        assertEquals(listOf("while-b-was-down", "after"), b2.received, "what was published while it was down waited, in order")
    }

    @Test
    fun aPeerAddress_isAWebSocket() {
        assertEquals("ws://store-b:8080/cluster", ClusterMesh.peerUri("ws://store-b:8080").toString())
        assertEquals("wss://store-b/cluster", ClusterMesh.peerUri(" wss://store-b/ ").toString())
        assertEquals("ws://store-b:8080/mesh", ClusterMesh.peerUri("ws://store-b:8080/mesh").toString())
        assertFailsWith<IllegalArgumentException> { ClusterMesh.peerUri("http://store-b:8080") }
        assertTrue(ClusterKey.from("x").contentEquals(ClusterKey.from("x")))
    }

    // :: Connections that say nothing, or lie

    /** A server at a peer's address that answers each connection with [hello] (or nothing), and counts them. */
    private fun fakePeer(hello: ((connection: Int) -> String?)): Pair<Javalin, AtomicInteger> {
        val connections = AtomicInteger()
        val server = Javalin.create { config ->
            config.routes.ws(ClusterMesh.PATH) { ws ->
                ws.onConnect { ctx -> hello(connections.incrementAndGet())?.let(ctx::send) }
            }
        }.start("127.0.0.1", 0)
        return server to connections
    }

    @Test
    fun aPeerThatGoesSilentInTheHandshake_isGivenUpOn_andTriedAgain() {
        val a = node()
        val (silent, connections) = fakePeer { null }
        try {
            a.mesh.start(listOf("ws://127.0.0.1:${silent.port()}"))
            // it waited forever on the first connection
            waitFor("a second attempt") { connections.get() >= 2 }
            assertEquals(0, a.mesh.readyLinks)
        } finally {
            silent.stop()
        }
    }

    @Test
    fun aPeerThatClaimsThisInstancesName_isNotTakenForThisInstance() {
        val a = node()
        // before the proof anyone may claim a name; a link that believed it would stop for good
        val (impostor, connections) = fakePeer { """{"protocol":1,"node":"${a.mesh.nodeId}","challenge":"not-one-of-ours"}""" }
        try {
            a.mesh.start(listOf("ws://127.0.0.1:${impostor.port()}"))
            waitFor("the link keeps trying") { connections.get() >= 3 }
        } finally {
            impostor.stop()
        }
    }

    @Test
    fun aConnectionThatDoesNotProveTheKeyInTime_isClosed() {
        val a = node()
        val closed = java.util.concurrent.LinkedBlockingQueue<Int>()
        java.net.http.HttpClient.newHttpClient().newWebSocketBuilder()
            .buildAsync(java.net.URI("${a.address}${ClusterMesh.PATH}"), object : java.net.http.WebSocket.Listener {
                override fun onClose(webSocket: java.net.http.WebSocket, statusCode: Int, reason: String): java.util.concurrent.CompletionStage<*>? {
                    closed += statusCode
                    return null
                }
            }).get(5, java.util.concurrent.TimeUnit.SECONDS)
        // it gets the challenge, and says nothing
        assertEquals(ClusterMesh.CLOSE_REFUSED, closed.poll(10, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(emptySet(), a.mesh.connectedPeers)
    }

    @Test
    fun publishingWhileTheMeshCloses_goesNowhere_andFailsNoOne() {
        val a = node()
        val b = node()
        a.mesh.start(listOf(b.address))
        waitFor("connected") { a.mesh.readyLinks == 1 }
        a.mesh.close()
        // a session renewed while the backend stops tells the mesh: it must not throw into that renewal
        a.mesh.publish("test", "too late")
        Thread.sleep(200)
        assertEquals(emptyList(), b.received)
    }

    @Test
    fun aPeersName_goesToTheLogPrintable_andShort() {
        assertEquals("node-1", ClusterMesh.loggable("node-1"))
        assertEquals("a?b??c", ClusterMesh.loggable("a\nb\u001B\u0000c"))
        assertEquals(67, ClusterMesh.loggable("x".repeat(500)).length)
    }
}
