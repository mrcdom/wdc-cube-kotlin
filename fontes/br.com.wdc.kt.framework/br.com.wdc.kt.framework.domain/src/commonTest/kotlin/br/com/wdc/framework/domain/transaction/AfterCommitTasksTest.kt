package br.com.wdc.framework.domain.transaction

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AfterCommitTasksTest {

    private val ran = ArrayList<String>()

    @Test
    fun drain_handsEachTaskOverOnce_inSchedulingOrder() = runTest {
        val tasks = AfterCommitTasks()
        tasks.add { ran += "a" }
        tasks.add { ran += "b" }

        val drained = tasks.drain()
        assertEquals(2, drained.size)
        // whoever closes the transaction asks once more on a repeated close: nothing is left to run twice
        assertTrue(tasks.drain().isEmpty())

        AfterCommitTasks.runAll(drained)
        assertEquals(listOf("a", "b"), ran)
    }

    @Test
    fun aTaskThatThrowsAnError_doesNotStopTheFollowingOnes_norReachTheCaller() = runTest {
        val tasks = listOf<suspend () -> Unit>(
            { throw AssertionError("broken task (test)") },
            { ran += "after" },
        )

        AfterCommitTasks.runAll(tasks)

        assertEquals(listOf("after"), ran)
    }

    @Test
    fun aTaskThatTimesOut_doesNotStopTheFollowingOnes() = runTest {
        val tasks = listOf<suspend () -> Unit>(
            { withTimeout(10) { awaitCancellation() } },
            { ran += "after" },
        )

        // the cancellation is the task's own; it is handed to the caller only after every task ran
        assertFailsWith<TimeoutCancellationException> { AfterCommitTasks.runAll(tasks) }

        assertEquals(listOf("after"), ran)
    }
}
