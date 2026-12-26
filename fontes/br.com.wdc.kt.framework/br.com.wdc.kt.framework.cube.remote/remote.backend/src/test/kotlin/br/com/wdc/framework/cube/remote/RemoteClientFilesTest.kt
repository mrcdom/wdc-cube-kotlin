package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.gson.JsonExtensibleObjectOutput
import br.com.wdc.framework.cube.ChosenFile
import br.com.wdc.framework.cube.ClientFileException
import com.google.gson.stream.JsonWriter
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.StringWriter
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The reads of the client's files: a read waits for its pieces, and fails when the connection that had to send them ends. */
class RemoteClientFilesTest {

    private val file = ChosenFile("f1", "a.txt", 5, "text/plain")

    private fun frame(request: Long, last: Boolean, piece: String): ByteBuffer {
        val header = "{\"request\":$request,\"last\":$last}".encodeToByteArray()
        val bytes = piece.encodeToByteArray()
        return ByteBuffer.allocate(4 + header.size + bytes.size).putInt(header.size).put(header).put(bytes).flip()
    }

    @Test
    fun aRead_isAskedForInTheNextMessage_andTakesItsPieces() = runBlocking {
        var flushes = 0
        val files = RemoteClientFiles { flushes++ }
        val read = files.request(file, 8, head = false)
        assertEquals(1, flushes, "the host is told to write")
        assertTrue(files.hasRequestsDue())

        val out = StringWriter()
        val json = JsonExtensibleObjectOutput(JsonWriter(out))
        json.beginObject()
        files.write(json, files.takeDue())
        json.endObject()
        json.flush()
        assertEquals("{\"fileRequests\":[{\"request\":1,\"id\":\"f1\",\"limit\":8}]}", out.toString())
        assertFalse(files.hasRequestsDue(), "asked once")

        files.receive(frame(1, false, "hel"))
        files.receive(frame(1, true, "lo"))
        assertEquals("hello", read().decodeToString())
    }

    @Test
    fun aRequestTakenForAMessageThatDidNotGo_isAskedAgain() {
        val files = RemoteClientFiles {}
        files.request(file, 8, head = false)
        val taken = files.takeDue()
        files.putBack(taken)
        assertEquals(taken, files.takeDue())
    }

    @Test
    fun aRead_failsWhenTheConnectionEnds() = runBlocking {
        val files = RemoteClientFiles {}
        val read = files.request(file, 8, head = false)
        val waited = async { assertFailsWith<ClientFileException> { read() }.reason }
        files.failAll("the connection ended")
        assertEquals(ClientFileException.Reason.GONE, withTimeout(5_000) { waited.await() })

        // what the client still sends of it is dropped
        files.receive(frame(1, true, "hello"))
        assertEquals(ClientFileException.Reason.GONE, assertFailsWith<ClientFileException> { read() }.reason)
    }

    @Test
    fun aHead_isCutAtItsLimit_andAFrameThatDoesNotParse_isDropped() = runBlocking {
        val files = RemoteClientFiles {}
        files.receive(ByteBuffer.wrap(byteArrayOf(0, 0, 0, 9, 1, 2)))
        val head = files.request(file, 2, head = true)
        files.receive(frame(1, false, "hello"))
        assertEquals("he", head().decodeToString())
    }

    @Test
    fun aFrameWhoseLastIsNoBoolean_isDropped_beforeItsBytesCount() = runBlocking {
        val files = RemoteClientFiles {}
        val read = files.request(file, 8, head = false)
        val header = "{\"request\":1,\"last\":\"yes\"}".encodeToByteArray()
        files.receive(ByteBuffer.allocate(4 + header.size + 3).putInt(header.size).put(header).put("bad".encodeToByteArray()).flip())
        files.receive(frame(1, true, "hello"))
        assertEquals("hello", read().decodeToString())
    }

    @Test
    fun aPieceOfOneFile_keepsTheReadsWaitingBehindItAlive() = runBlocking {
        val files = RemoteClientFiles {}
        files.request(file, 8, head = false)
        val second = files.request(ChosenFile("f2", "b.txt", 2, "text/plain"), 8, head = false)
        val before = System.currentTimeMillis()
        Thread.sleep(5)
        files.receive(frame(1, false, "hel"))
        // the second read heard of its client although the piece was the first file's
        val reads = RemoteClientFiles::class.java.getDeclaredField("reads").apply { isAccessible = true }.get(files) as Map<*, *>
        val waiting = reads[2L] as RemoteClientFiles.Read
        assertTrue(waiting.lastHeard > before)
        files.receive(frame(2, true, "ok"))
        assertEquals("ok", second().decodeToString())
    }
}
