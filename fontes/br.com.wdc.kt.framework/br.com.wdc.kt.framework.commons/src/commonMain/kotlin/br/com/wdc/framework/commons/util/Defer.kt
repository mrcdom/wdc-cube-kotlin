package br.com.wdc.framework.commons.util

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Actions to run later, the last pushed first — what a start-up registers to undo itself at shutdown.
 *
 * Every action runs, also when one before it failed: the first failure is thrown once all have run, with the others
 * suppressed in it. (An action that fails must not keep the ones under it — closing a pool, say — from running.)
 * Actions may be pushed from any thread: the list is swapped whole, so one pushed while it runs waits for the next run.
 */
@OptIn(ExperimentalAtomicApi::class)
class Defer : AutoCloseable {

    private val actions = AtomicReference<List<() -> Unit>>(emptyList())

    fun push(action: () -> Unit) {
        while (true) {
            val now = actions.load()
            if (actions.compareAndSet(now, now + action)) return
        }
    }

    override fun close() {
        run()
    }

    fun run() {
        val toRun = actions.exchange(emptyList())
        var failure: Throwable? = null
        for (i in toRun.indices.reversed()) {
            try {
                toRun[i]()
            } catch (e: Throwable) {
                // the same failure from two actions is told once: a throwable cannot suppress itself
                if (failure == null) failure = e else if (failure !== e) failure.addSuppressed(e)
            }
        }
        failure?.let { throw it }
    }

    /** Takes over the actions of [other], which run before the ones already here. */
    fun absorb(other: Defer) {
        val taken = other.actions.exchange(emptyList())
        while (true) {
            val now = actions.load()
            if (actions.compareAndSet(now, now + taken)) return
        }
    }
}
