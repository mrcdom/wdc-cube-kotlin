package br.com.wdc.framework.cube

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * What the scope fields held before a navigation changed them, so that a navigation that fails puts the composition
 * back as it was, without walking the places again.
 *
 * The composition lives in scopes: a child hands its scope to its parent's slot, which puts it in a field of the
 * parent's scope, and what the views show is in fields too. Every scope belongs to its application (each presenter
 * is made with its scope, bound in its constructor; a scope put in a field of a bound one is bound with it), and while
 * a navigation of that application runs, each field that changes keeps here, in the navigation's journal, the value it
 * had first and the last value written. A redirect takes over the journal of the navigation it interrupts, so undoing
 * it goes back to before the first one.
 *
 * Undoing gives back only what the navigation still holds: a field that no longer has the last value written was
 * written since by someone else — the view, with [Scope.setSilently], mirroring what the user types — and keeps that
 * value. The others get their first value back, in the reverse order of their first changes, and a repaint where it
 * differs from the current one. A kept field ([Scope.keptProp]) never comes here.
 *
 * What a navigation changes in a presenter it reuses, and what a slot does, has to be in a scope field, or in the
 * presenter's own state ([AbstractPresenter.state]), to be undone: a plain `var` is not, and neither is a change inside an object already assigned (a field of a nested
 * object; a list, a set or a map is copied when assigned, so it cannot be changed in place). What a navigation starts
 * or stops outside the fields — a timer, a subscription, a load — goes through [CubeApplication.afterCommit].
 *
 * The children made while the navigation runs ([ChildPresenter]) are kept too: undoing releases them, so the owners'
 * children are those from before the navigation.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class ScopeJournal {

    /** A field a journal can read and give a value back to. */
    interface Journaled {
        val current: Any?

        /** Gives the field [value] back, with a repaint only when that differs from the current one. */
        fun restore(value: Any?)
    }

    private class Entry(val field: Journaled, val before: Any?, val written: Any?)

    /**
     * Each changed field, in the order they first changed, with its first value and the last one written. Replaced
     * whole, by compare-and-set: a field may be changed on another thread than the navigation's.
     */
    private val entries = AtomicReference<List<Entry>>(emptyList())

    /** The children made meanwhile ([ChildPresenter]), in the order they were made. */
    private val childrenMade = AtomicReference<List<ChildPresenter<*, *, *>>>(emptyList())

    /** [child] was made while the navigation runs: undoing releases it. */
    fun childMade(child: ChildPresenter<*, *, *>) {
        while (true) {
            val now = childrenMade.load()
            if (childrenMade.compareAndSet(now, now + child)) return
        }
    }

    /** [field] changes from [before] to [written]: its first value is kept, and the last one written. */
    fun record(field: Journaled, before: Any?, written: Any?) {
        while (true) {
            val now = entries.load()
            val at = now.indexOfFirst { it.field === field }
            val next = if (at < 0) {
                now + Entry(field, before, written)
            } else {
                now.toMutableList().also { it[at] = Entry(field, now[at].before, written) }
            }
            if (entries.compareAndSet(now, next)) return
        }
    }

    /**
     * Releases the children made meanwhile, last made first, then gives every field changed meanwhile its first value
     * back, the last first changed first, unless it no longer holds what the navigation wrote: what a child's release
     * changes is undone too. Throws the first failure.
     */
    fun undo() {
        var failure: Throwable? = null
        for (child in childrenMade.exchange(emptyList()).asReversed()) {
            try {
                child.leave()
            } catch (e: Throwable) {
                failure = joined(failure, e)
            }
        }
        val changed = entries.exchange(emptyList())
        for (entry in changed.asReversed()) {
            try {
                if (entry.field.current == entry.written) entry.field.restore(entry.before)
            } catch (e: Throwable) {
                failure = joined(failure, e)
            }
        }
        failure?.let { throw it }
    }
}
