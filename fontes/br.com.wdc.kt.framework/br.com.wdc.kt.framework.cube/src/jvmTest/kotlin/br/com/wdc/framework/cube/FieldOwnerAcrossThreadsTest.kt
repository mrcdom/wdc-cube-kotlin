package br.com.wdc.framework.cube

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * `touch` and `setSilently` find the scope's own field with a probe of the calling thread: reads and probes on another
 * thread at the same time neither pass a field of another scope nor refuse the scope's own.
 */
class FieldOwnerAcrossThreadsTest {

    private class Page : Scope() {
        var count: Int by prop(0)
        var typed: String? by prop(null)
    }

    @Test
    fun aProbeOnOneThread_isNotPassedNorFailed_byTheReadsAndProbesOfAnother() {
        val page = Page()
        val other = Page()
        val stop = AtomicBoolean(false)
        val failure = AtomicReference<Throwable?>(null)
        val started = CountDownLatch(2)

        // another thread reads the page's own field, and probes the page's own fields, all the time
        val reader = thread {
            started.countDown()
            while (!stop.get()) {
                page.count
                page.typed
            }
        }
        val prober = thread {
            started.countDown()
            try {
                while (!stop.get()) page.setSilently(page::typed, "y")
            } catch (e: Throwable) {
                failure.set(e)
            }
        }
        started.await()
        try {
            repeat(20_000) {
                assertFailsWith<IllegalArgumentException>("a field of another scope is refused") { page.touch(other::count) }
                page.touch(page::count)
            }
        } finally {
            stop.set(true)
            reader.join()
            prober.join()
        }
        assertNull(failure.get(), "the page's own field was refused on the other thread")
    }
}
