package br.com.wdc.framework.cube.remote.bridge

import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.DataView
import org.khronos.webgl.Uint8Array
import org.w3c.files.Blob
import kotlin.coroutines.cancellation.CancellationException
import kotlin.js.Promise

/** A file the user chose, as an event tells the host about it: its content stays in the page until the host asks for it. */
external interface ChosenFile {
    val id: String
    val name: String
    val size: Number
    val type: String
}

/** How far a file being sent has gone: [sent] of [total] bytes, [done] once its last piece went. */
data class FileProgress(val id: String, val name: String, val sent: Int, val total: Int, val done: Boolean)

/** The size of the pieces a file goes in, each in a binary frame of its own. */
const val FILE_PIECE: Int = 32 * 1024

/** A file's piece: four bytes (big-endian) with the length of the header, the header (JSON), then the bytes. */
internal fun fileFrame(header: dynamic, bytes: Uint8Array = Uint8Array(0)): ArrayBuffer {
    val head: Uint8Array = js("new TextEncoder()").encode(JSON.stringify(header)).unsafeCast<Uint8Array>()
    val frame = Uint8Array(4 + head.length + bytes.length)
    DataView(frame.buffer).setUint32(0, head.length)
    frame.set(head, 4)
    frame.set(bytes, 4 + head.length)
    return frame.buffer
}

/**
 * The files the user chose, kept by id until the host reads them, and the answers to the host's requests: the bytes
 * it asks for, in pieces, or why they cannot go.
 */
class ClientFiles {
    private val files = HashMap<String, Blob>()
    private val listeners = mutableListOf<(FileProgress) -> Unit>()
    private var ids = 0
    private val sending = Mutex()

    /** Keeps the files the user chose (a `File` or a `Blob` each), and tells what an event sends of them. */
    fun choose(chosen: List<Blob>): Array<ChosenFile> = chosen.map { file ->
        val id = "c" + ++ids
        files[id] = file
        val out: dynamic = js("({})")
        out.id = id
        out.name = nameOf(file)
        out.size = file.size
        out.type = file.type
        out.unsafeCast<ChosenFile>()
    }.toTypedArray()

    /** Tells [listener] how each file goes; returns what stops telling it. */
    fun onProgress(listener: (FileProgress) -> Unit): () -> Unit {
        listeners.add(listener)
        return { listeners.remove(listener) }
    }

    /** Forgets every file the user chose: the page stopped, and no host will ask for them. */
    fun clear() = files.clear()

    /** Forgets the files that form data which will not go names (an event refused, or fields dropped). */
    internal fun forgetIn(formMap: dynamic) {
        val keys = js("Object.keys")
        for (vsid in keys(formMap).unsafeCast<Array<String>>()) {
            val form = formMap[vsid]
            if (form == null || jsTypeOf(form) != "object") continue
            for (field in keys(form).unsafeCast<Array<String>>()) {
                val value = form[field]
                if (!js("Array.isArray")(value).unsafeCast<Boolean>()) continue
                for (file in value.unsafeCast<Array<dynamic>>()) {
                    if (file != null && jsTypeOf(file.id) == "string" && jsTypeOf(file.size) == "number") {
                        files.remove(file.id as String)
                    }
                }
            }
        }
    }

    /**
     * Answers the host's requests, one file after the other, after the ones already going out. [send] puts a frame on
     * the connection the requests came on, and says false once that connection is gone: the rest is not sent (the host
     * fails those reads).
     */
    @OptIn(DelicateCoroutinesApi::class)
    internal fun answer(requests: List<dynamic>, send: (ArrayBuffer) -> Boolean): Job = GlobalScope.launch {
        sending.withLock {
            for (request in requests) {
                if (!answerOne(request, send)) return@withLock
            }
        }
    }

    private suspend fun answerOne(request: dynamic, send: (ArrayBuffer) -> Boolean): Boolean {
        val number = request.request
        val id = request.id as String
        val limit = (request.limit as Number).toInt()
        val head = request.head == true
        val file = files[id] ?: return send(fileFrame(failed(number, "gone")))
        val size = file.size.toInt()
        if (!head && size > limit) return send(fileFrame(failed(number, "tooLarge")))
        val total = if (head) minOf(size, limit) else size
        var sent = 0
        do {
            val end = minOf(sent + FILE_PIECE, total)
            val bytes = try {
                Uint8Array(file.slice(sent, end).asDynamic().arrayBuffer().unsafeCast<Promise<ArrayBuffer>>().await())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                return send(fileFrame(failed(number, "unreadable")))
            }
            val last = end >= total
            val header: dynamic = js("({})")
            header.request = number
            header.last = last
            if (!send(fileFrame(header, bytes))) return false
            sent = end
            tell(FileProgress(id, nameOf(file), sent, total, last))
        } while (sent < total)
        if (!head) files.remove(id) // read whole: the host has it
        return true
    }

    private fun failed(request: dynamic, why: String): dynamic {
        val header: dynamic = js("({})")
        header.request = request
        header.failed = why
        return header
    }

    private fun tell(progress: FileProgress) {
        for (listener in listeners.toList()) {
            try {
                listener(progress)
            } catch (e: Throwable) {
                console.warn("Remote bridge: a file progress listener failed", e)
            }
        }
    }

    private fun nameOf(file: Blob): String = (file.asDynamic().name as? String) ?: ""
}
