package br.com.wdc.framework.commons.util

/**
 * Actions to run later, the last pushed first — what a start-up registers to undo itself at shutdown.
 *
 * Every action runs, also when one before it failed: the first failure is thrown once all have run, with the others
 * suppressed in it. (An action that fails must not keep the ones under it — closing a pool, say — from running.)
 */
class Defer : AutoCloseable {

    private var actions = ArrayList<() -> Unit>()

    fun push(action: () -> Unit) {
        actions.add(action)
    }

    override fun close() {
        run()
    }

    fun run() {
        val toRun = actions
        actions = ArrayList()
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
        actions.addAll(other.actions)
        other.actions = ArrayList()
    }
}
