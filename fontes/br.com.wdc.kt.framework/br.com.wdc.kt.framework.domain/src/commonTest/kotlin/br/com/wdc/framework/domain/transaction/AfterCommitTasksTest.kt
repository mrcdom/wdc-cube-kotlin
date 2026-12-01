package br.com.wdc.framework.domain.transaction

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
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
}
