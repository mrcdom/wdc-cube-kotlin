package br.com.wdc.framework.cube.test

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * The history of an application under test, as a browser keeps it: the entries, the current one, and what each
 * publication did. An address published that is the current entry's is no change. One published to replace takes the
 * current entry's place, or goes back to the entry before when it is that address; any other is a new entry, and the
 * entries after the current one are gone.
 */
@OptIn(ExperimentalAtomicApi::class)
class TestHistory internal constructor() {

    /** What a publication or a step back did to the history. */
    enum class Step {
        /** A new entry. */
        PUSH,

        /** The current entry's address changed. */
        REPLACE,

        /** Back to the entry before. */
        BACK,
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

    internal fun publish(address: String, replace: Boolean) {
        update {
            val now = if (it.current < 0) null else it.entries[it.current]
            when {
                address == now -> it
                it.current < 0 -> State(listOf(address), 0, it.changes + Change(Step.PUSH, address))
                replace && it.current > 0 && address == it.entries[it.current - 1] ->
                    State(it.entries, it.current - 1, it.changes + Change(Step.BACK, address))
                replace -> State(
                    it.entries.toMutableList().also { entries -> entries[it.current] = address },
                    it.current,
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
