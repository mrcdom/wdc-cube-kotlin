package br.com.wdc.framework.commons.util

import kotlin.test.assertFailsWith
import kotlin.test.Test
import kotlin.test.assertEquals

/** The clean-up stack a start-up builds as it goes: what was set up last is undone first. */
class DeferTest {

    private val done = ArrayList<String>()

    @Test
    fun actionsRun_lastPushedFirst_andOnlyOnce() {
        val defer = Defer()
        defer.push { done += "pool" }
        defer.push { done += "server" }
        defer.push { done += "listener" }

        defer.run()
        assertEquals(listOf("listener", "server", "pool"), done)

        // what ran is gone: closing afterwards undoes nothing twice
        defer.run()
        defer.close()
        assertEquals(listOf("listener", "server", "pool"), done)

        Defer().use { scoped -> scoped.push { done += "scoped" } }
        assertEquals("scoped", done.last())
    }

    @Test
    fun absorb_takesOverTheOthersActions_andRunsThemFirst() {
        val outer = Defer()
        val inner = Defer()
        outer.push { done += "outer" }
        inner.push { done += "inner 1" }
        inner.push { done += "inner 2" }

        outer.absorb(inner)
        inner.run()
        assertEquals(emptyList<String>(), done)

        outer.run()
        assertEquals(listOf("inner 2", "inner 1", "outer"), done)
    }

    @Test
    fun anActionThatFails_doesNotKeepTheOnesUnderIt_fromRunning() {
        val defer = Defer()
        defer.push { done += "pool" }
        defer.push { throw IllegalStateException("the server would not stop") }
        defer.push { throw IllegalArgumentException("nor the listener") }

        val failure = assertFailsWith<IllegalArgumentException> { defer.run() }

        // the first failure is the one thrown, the other goes with it, and the pool was closed all the same
        assertEquals("the server would not stop", failure.suppressed.single().message)
        assertEquals(listOf("pool"), done)
        // and nothing is left to run again
        defer.run()
        assertEquals(listOf("pool"), done)
    }

    @Test
    fun theSameFailureFromTwoActions_isThrownOnce_andTheOthersRun() {
        val defer = Defer()
        val shared = IllegalStateException("the same failure")
        defer.push { done += "pool" }
        defer.push { throw shared }
        defer.push { throw shared }

        val failure = assertFailsWith<IllegalStateException> { defer.run() }

        kotlin.test.assertSame(shared, failure)
        assertEquals(0, failure.suppressed.size)
        assertEquals(listOf("pool"), done)
    }

    @Test
    fun actionsPushedFromManyThreads_allRun() {
        val defer = Defer()
        val ran = java.util.concurrent.atomic.AtomicInteger()
        val threads = (1..8).map {
            Thread { repeat(1000) { defer.push { ran.incrementAndGet() } } }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        defer.run()
        assertEquals(8000, ran.get())
    }
}
