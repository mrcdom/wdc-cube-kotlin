package br.com.wdc.framework.cube

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Content a presenter hands the user — built (a CSV export) or stored (an attachment) — for a view to open or save.
 * A field holds it: a link the user follows (a `prop<Download?>`, or one in a list), or a file to save at once (a
 * [Scope.downloadProp], which empties once the file is fetched). Each technology turns it into what it serves: a
 * remote host into a short-lived signed address of the session's (`{"name", "type", "url"}`), a browser view into a
 * link to the content, a desktop or mobile view into a file saved where the user says.
 *
 * The content is read when the file is fetched, off the turn of the actions; built content is given as bytes, stored
 * content as a call that reads it. Each download is its own: two are equal only when they are the same one.
 */
@OptIn(ExperimentalAtomicApi::class)
class Download private constructor(
    val name: String,
    val type: String,
    /** Whether the file is shown rather than saved ([inline]). */
    val isInline: Boolean,
    private val read: suspend () -> ByteArray,
) {

    private val fetchedListeners = AtomicReference<List<() -> Unit>>(emptyList())

    /**
     * The same content, to show rather than save (`Content-Disposition: inline`: a PDF in a tab of its own). A remote
     * host serves it in a sandbox of its own, so that what it holds cannot act as the page.
     */
    fun inline(): Download = Download(name, type, true, read)

    /** The content; called by what serves the file when it is fetched, off the turn of the actions. */
    suspend fun content(): ByteArray = read()

    /** Runs [listener], in a turn of the actions, once the file was fetched. */
    internal fun whenFetched(listener: () -> Unit) {
        while (true) {
            val listeners = fetchedListeners.load()
            if (fetchedListeners.compareAndSet(listeners, listeners + listener)) return
        }
    }

    /**
     * The file was fetched: what waits for it runs (a [Scope.downloadProp] empties). Called by a host that serves the
     * file at an address, once it wrote the whole body, in a turn of the actions of the application whose scope holds
     * it. A local view never calls it: it takes the file while drawing, with [Scope.setSilently].
     */
    fun fetched() {
        fetchedListeners.exchange(emptyList()).forEach { it() }
    }

    companion object {
        /** Content to save (`Content-Disposition: attachment`). */
        fun of(name: String, type: String, content: ByteArray): Download {
            val copy = content.copyOf()
            return Download(name, type, false) { copy.copyOf() }
        }

        /** Content to save, read when the file is fetched. */
        fun of(name: String, type: String, content: suspend () -> ByteArray): Download = Download(name, type, false, content)
    }
}
