package br.com.wdc.framework.cube.test

import br.com.wdc.framework.cube.HistoryReplace
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * The history of an application under test, as a browser keeps it: the entries, the current one, and what each
 * publication did. An address published that is the current entry's is no change. One published to replace takes the
 * current entry's place, and that of the entries just before it under the place the application named
 * (`flipReplacing(upTo)`), or goes back to the entry before them when it is that address; any other is a new entry,
 * and the entries after the current one are gone. As a browser client, it looks back over the 32 entries before the
 * current one at most: the addresses each entry keeps (`history.state.trail`).
 */
@OptIn(ExperimentalAtomicApi::class)
class TestHistory internal constructor() {

    /** What a publication or a step back did to the history. */
    enum class Step {
        /** A new entry. */
        PUSH,

        /** The current entry's address changed; replacing entries before it too, the earliest is current. */
        REPLACE,

        /** Back to an entry before. */
        BACK,
    }

    private companion object {
        /** How many entries before the current one a replace looks back over, as a browser client's trail keeps. */
        const val TRAIL_LIMIT = 32
    }

    /** A change of the history: what it did and the address it left current. */
    data class Change(val step: Step, val address: String)

    private class State(val entries: List<String>, val current: Int, val changes: List<Change>)

    private val state = AtomicReference(State(emptyList(), -1, emptyList()))

    private inline fun update(next: (State) -> State): State {
        while (true) {
            val before = state.load()
            val after = next(before)
            if (state.compareAndSet(before, after)) return after
        }
    }

    /** The address now; `null` before any. */
    val current: String? get() = state.load().let { if (it.current < 0) null else it.entries[it.current] }

    /** The entries, the first to the last, the current one among them. */
    val entries: List<String> get() = state.load().entries

    /** The index of the current entry; `-1` before any. */
    val currentIndex: Int get() = state.load().current

    /** What each publication and step back did, in order; the start is none. */
    val changes: List<Change> get() = state.load().changes

    /** Forgets the changes so far; the entries stay. */
    fun clearChanges() {
        update { State(it.entries, it.current, emptyList()) }
    }

    internal fun start(address: String) {
        update { State(listOf(address), 0, emptyList()) }
    }

    internal fun stepBack(): String {
        val after = update {
            if (it.current < 1) {
                throw AssertionError("The history is at its first entry: there is no entry to go back to")
            }
            val back = it.current - 1
            State(it.entries, back, it.changes + Change(Step.BACK, it.entries[back]))
        }
        return after.entries[after.current]
    }

    internal fun publish(address: String, replace: HistoryReplace?) {
        update {
            val now = if (it.current < 0) null else it.entries[it.current]
            // the current entry, and those just before it under the place the application named, among the 32 a browser
            // client keeps: the address lands on the earliest, or steps back onto the entry before them when it is that
            // one and among those 32; the entries after stay, as a browser keeps them for Forward
            val first = maxOf(0, it.current - TRAIL_LIMIT)
            val landing = if (replace == null || it.current < 0) it.current
            else it.current - replace.entriesBefore(it.entries.subList(first, it.current))
            when {
                address == now -> it
                it.current < 0 -> State(listOf(address), 0, it.changes + Change(Step.PUSH, address))
                replace != null && landing > first && address == it.entries[landing - 1] ->
                    State(it.entries, landing - 1, it.changes + Change(Step.BACK, address))
                replace != null -> State(
                    it.entries.toMutableList().also { entries -> entries[landing] = address },
                    landing,
                    it.changes + Change(Step.REPLACE, address),
                )
                else -> State(
                    it.entries.subList(0, it.current + 1) + address,
                    it.current + 1,
                    it.changes + Change(Step.PUSH, address),
                )
            }
        }
    }
}
