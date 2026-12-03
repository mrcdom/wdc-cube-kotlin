package br.com.wdc.framework.cube

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * What the scope fields held before a navigation changed them, so that a navigation that fails puts the composition
 * back as it was, without walking the places again.
 *
 * The composition lives in scopes: a child hands its scope to its parent's slot, which puts it in a field of the
 * parent's scope, and what the views show is in fields too. Every scope belongs to its application (each presenter
 * is made with its scope, bound in its constructor; a scope put in a field of a bound one is bound with it), and while a navigation of
 * that application runs, each field that changes keeps here, in the navigation's journal, the value it had first. A
 * redirect takes over the journal of the navigation it interrupts, so undoing it goes back to before the first one.
 * Undoing gives each field that value back, in the reverse order of their first changes, and asks for a repaint where
 * it differs from the current one.
 *
 * What a navigation changes in a presenter it reuses, and what a slot does, has to be in a scope field to be undone:
 * a presenter's private field is not, and neither is a change inside an object already assigned (an element added to
 * a list in place). A field does not know who changes it: a change made to the application's scopes while the
 * navigation runs, by something else than the navigation, is recorded and undone too.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class ScopeJournal {

    private class Entry(val key: Any, val restore: () -> Unit)

    /**
     * The way to give each changed field its first value back, in the order they first changed. Replaced whole, by
     * compare-and-set: a field may be changed on another thread than the navigation's (a view's, a socket's).
     */
    private val entries = AtomicReference<List<Entry>>(emptyList())

    /** A field ([key]) about to change: [restore] gives it the value it has now, if it is the first change. */
    fun record(key: Any, restore: () -> Unit) {
        while (true) {
            val now = entries.load()
            if (now.any { it.key === key }) return
            if (entries.compareAndSet(now, now + Entry(key, restore))) return
        }
    }

    /** Gives every field changed meanwhile its first value back, the last first changed first. Throws the first failure. */
    fun undo() {
        val restorers = entries.exchange(emptyList())
        var failure: Throwable? = null
        for (entry in restorers.asReversed()) {
            try {
                entry.restore()
            } catch (e: Throwable) {
                if (failure == null) failure = e else failure.addSuppressed(e)
            }
        }
        failure?.let { throw it }
    }
}
