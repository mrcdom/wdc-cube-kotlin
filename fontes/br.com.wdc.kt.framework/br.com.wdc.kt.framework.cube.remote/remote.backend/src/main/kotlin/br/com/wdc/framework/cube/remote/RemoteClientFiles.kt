package br.com.wdc.framework.cube.remote

import br.com.wdc.framework.commons.log.Log
import br.com.wdc.framework.commons.serialization.ExtensibleObjectOutput
import br.com.wdc.framework.cube.ChosenFile
import br.com.wdc.framework.cube.ClientFileException
import br.com.wdc.framework.cube.ClientFileException.Reason
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong

/**
 * The files a session reads from its client ([br.com.wdc.framework.cube.CubeApplication.clientFile]): each read goes
 * in the next message as a request (`"fileRequests"`), and the client answers on the same connection, in binary
 * frames of pieces of the file. The connection is the authority: only the client of this session's socket can answer,
 * and only what was asked.
 *
 * A frame is four bytes (big-endian) with the length of its header, the header in JSON — `{"request": n}`, with
 * `"last": true` on the last piece, or `{"request": n, "failed": "tooLarge" | "unreadable" | "gone"}` — and the piece.
 * A read waits [IDLE_MILLIS] at most between two pieces; a connection that ends fails the reads it carried.
 */
internal class RemoteClientFiles(
    /** Asks for a message, which carries the requests due. */
    private val flush: () -> Unit,
) {

    companion object {
        /** The longest a read waits for the next piece of its file. */
        const val IDLE_MILLIS = 30_000L

        /** The longest header a frame may carry. */
        private const val MAX_HEADER = 1024

        private val LOG = Log.getLogger("RemoteClientFiles")
    }

    /** One read: what was asked, and what came of it so far. */
    class Read(val request: Long, val file: ChosenFile, val limit: Long, val head: Boolean) {
        val bytes = ByteArrayOutputStream()
        val done = CompletableDeferred<ByteArray>()

        @Volatile
        var lastHeard = System.currentTimeMillis()
    }

    private val requests = AtomicLong()
    private val reads = ConcurrentHashMap<Long, Read>()
    private val due = ConcurrentLinkedQueue<Read>()

    private fun fail(read: Read, reason: Reason, why: String) {
        reads.remove(read.request)
        read.done.completeExceptionally(ClientFileException(reason, "${read.file.name}: $why"))
    }

    /**
     * Asks the client for the file, in the next message, and answers the call that waits for it, off the turn of the
     * actions.
     */
    fun request(file: ChosenFile, limit: Long, head: Boolean): suspend () -> ByteArray {
        val read = Read(requests.incrementAndGet(), file, limit, head)
        reads[read.request] = read
        due.add(read)
        flush()
        return { await(read) }
    }

    private suspend fun await(read: Read): ByteArray {
        try {
            while (true) {
                val content = withTimeoutOrNull(IDLE_MILLIS) { read.done.await() }
                if (content != null) return content
                if (System.currentTimeMillis() - read.lastHeard >= IDLE_MILLIS) {
                    fail(read, Reason.GONE, "the client sent nothing for $IDLE_MILLIS ms")
                }
            }
        } catch (e: CancellationException) {
            fail(read, Reason.GONE, "cancelled")
            throw e
        } finally {
            reads.remove(read.request)
            due.remove(read)
        }
    }

    /** Whether a message is due to carry requests. */
    fun hasRequestsDue(): Boolean = due.isNotEmpty()

    /** Takes the requests due off the queue, for the message about to be written: each one is asked once. */
    fun takeDue(): List<Read> {
        val taken = ArrayList<Read>()
        while (true) taken.add(due.poll() ?: break)
        return taken
    }

    /** Requests taken for a message that did not go: the next one asks them. */
    fun putBack(taken: List<Read>) {
        taken.filter { reads[it.request] === it }.forEach(due::add)
    }

    /** Writes [taken] as `"fileRequests": [{"request", "id", "limit", "head"}]`. */
    fun write(json: ExtensibleObjectOutput, taken: List<Read>) {
        if (taken.isEmpty()) return
        json.name("fileRequests")
        json.beginArray()
        for (read in taken) {
            json.beginObject()
            json.name("request").value(read.request)
            json.name("id").value(read.file.id)
            json.name("limit").value(read.limit)
            if (read.head) json.name("head").value(true)
            json.endObject()
        }
        json.endArray()
    }

    /** A frame the client sent: a piece of a file asked for, or why it cannot send it. */
    fun receive(frame: ByteBuffer) {
        val buffer = frame.duplicate()
        val header: JsonObject
        try {
            val length = buffer.getInt()
            if (length <= 0 || length > MAX_HEADER || length > buffer.remaining()) {
                LOG.warn("A file frame with a header of {} bytes", length)
                return
            }
            val text = ByteArray(length).also(buffer::get)
            header = JsonParser.parseString(String(text, StandardCharsets.UTF_8)).asJsonObject
        } catch (e: RuntimeException) {
            LOG.warn("A file frame that does not parse: {}", e.message)
            return
        }
        val read = try {
            reads[header.get("request").asLong]
        } catch (e: RuntimeException) {
            LOG.warn("A file frame with no request: {}", header)
            return
        }
        // a read that failed already, or a request never made: what the client still sends of it is dropped
            ?: return
        // the client sends its files one after another: while it sends one, the others wait their turn, not idle
        val now = System.currentTimeMillis()
        reads.values.forEach { it.lastHeard = now }
        if (header.has("failed")) {
            val failed = header.get("failed").takeIf { it.isJsonPrimitive }?.asString ?: ""
            val reason = when (failed) {
                "tooLarge" -> Reason.TOO_LARGE
                "unreadable" -> Reason.UNREADABLE
                else -> Reason.GONE
            }
            fail(read, reason, "the client says $failed")
            return
        }
        val lastValue = header.get("last")
        if (lastValue != null && !(lastValue.isJsonPrimitive && lastValue.asJsonPrimitive.isBoolean)) {
            LOG.warn("A file frame whose last is no boolean: {}", header)
            return
        }
        val last = lastValue?.asBoolean == true
        synchronized(read) {
            var piece = buffer.remaining()
            if (read.bytes.size() + piece.toLong() > read.limit) {
                if (!read.head) {
                    fail(read, Reason.TOO_LARGE, "more than ${read.limit} bytes")
                    return
                }
                piece = (read.limit - read.bytes.size()).toInt()
            }
            val bytes = ByteArray(piece).also(buffer::get)
            read.bytes.write(bytes)
            if (last || read.head && read.bytes.size() >= read.limit) {
                reads.remove(read.request)
                read.done.complete(read.bytes.toByteArray())
            }
        }
    }

    /** The connection that carried the reads ended: each fails, and the client is asked again for none. */
    fun failAll(why: String) {
        due.clear()
        reads.values.toList().forEach { fail(it, Reason.GONE, why) }
    }
}
