package br.com.wdc.framework.cube

import br.com.wdc.framework.commons.storage.ClientStorage
import br.com.wdc.framework.commons.storage.InMemoryClientStorage
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** An application whose client is elsewhere installs one host, and its hooks go there; without one, each its default. */
class ClientHostTest {

    private class RecordingHost : ClientHost {
        val calls = ArrayList<String>()
        val session: ClientStorage = InMemoryClientStorage()
        val persistent: ClientStorage = InMemoryClientStorage()
        var started: (suspend () -> Unit)? = null

        override fun startOffTurn(call: suspend () -> Unit) {
            calls += "startOffTurn"
            started = call
        }

        override fun requestClientFile(file: ChosenFile, limit: Long, head: Boolean): suspend () -> ByteArray {
            calls += "requestClientFile ${file.name} $limit $head"
            return { ByteArray(0) }
        }

        override fun deliveriesSettled() {
            calls += "deliveriesSettled"
        }

        override fun decipherClientValue(text: String): String = "plain:$text"

        override fun sessionStore(): ClientStorage = session

        override fun persistentStore(): ClientStorage = persistent

        override fun updateHistory() {
            calls += "updateHistory"
        }

        override fun clientAddress(): String = "203.0.113.7"
    }

    private class HostedApp(host: ClientHost?) : CubeApplication() {
        init {
            if (host != null) useHost(host)
        }

        fun installAgain(host: ClientHost) = useHost(host)

        fun offTurn(call: suspend () -> Unit) = startOffTurn(call)

        fun settled() = deliveriesSettled()

        fun read(file: ChosenFile, limit: Long, head: Boolean) = requestClientFile(file, limit, head)
    }

    @Test
    fun theHooks_goToTheHostInstalled() = runTest {
        val host = RecordingHost()
        val app = HostedApp(host)
        var ran = false

        app.offTurn { ran = true }
        host.started!!()
        app.settled()
        app.updateHistory()
        val read = app.read(ChosenFile("f1", "photo.png", 10, "image/png"), 100, head = true)

        assertEquals(
            listOf("startOffTurn", "deliveriesSettled", "updateHistory", "requestClientFile photo.png 100 true"),
            host.calls,
        )
        assertTrue(ran)
        assertEquals(0, read().size)
        assertEquals("plain:abc", app.decipherClientValue("abc"))
        assertSame(host.session, app.clientSessionStore())
        assertSame(host.persistent, app.clientPersistentStore())
        assertEquals("203.0.113.7", app.clientAddress)
    }

    @Test
    fun aFileKeptHere_isReadHere_withAHostToo() = runTest {
        val host = RecordingHost()
        val app = HostedApp(host)
        val file = app.keepClientFile("a.txt", "text/plain", 5) { "hello".encodeToByteArray() }

        assertContentEquals("hello".encodeToByteArray(), app.clientFile(file, 8)())
        assertTrue(host.calls.none { it.startsWith("requestClientFile") }, "the host is not asked for it")
    }

    @Test
    fun withoutAHost_eachHookKeepsItsDefault() {
        val app = HostedApp(null)

        assertNull(app.clientAddress)
        assertSame(app.clientSessionStore(), app.clientSessionStore())
        app.clientPersistentStore().set("k", "v")
        assertEquals("v", app.clientPersistentStore().get("k"))
        assertFailsWith<UnsupportedOperationException> { app.decipherClientValue("abc") }
        app.updateHistory()
        app.settled()
    }

    @Test
    fun aSecondHost_isRefused() {
        val app = HostedApp(RecordingHost())

        val refused = assertFailsWith<IllegalStateException> { app.installAgain(RecordingHost()) }
        assertEquals("The application's host is installed already", refused.message)
    }
}
