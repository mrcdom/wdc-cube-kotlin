package br.com.wdc.framework.cube.todomvc.support

import kotlinx.coroutines.CompletableDeferred

/**
 * A call held on the way: the caller suspends in [pass] until the test [opens][open] the gate. That is how a test
 * makes a service call slow without depending on real time.
 */
class Gate {

    private val entered = CompletableDeferred<Unit>()
    private val opened = CompletableDeferred<Unit>()

    /** Called by the service: tells the test the call arrived, then waits for it to open. */
    internal suspend fun pass() {
        entered.complete(Unit)
        opened.await()
    }

    /** Whether the call arrived at the gate (the test runs the coroutines due first). */
    val hasEntered: Boolean get() = entered.isCompleted

    fun open() {
        opened.complete(Unit)
    }
}
