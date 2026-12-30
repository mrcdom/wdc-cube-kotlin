package br.com.wdc.framework.commons.concurrent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProgressSinkTest {

    @Test
    fun none_dropsEveryReport_andIsAlwaysWanted() {
        val none = ProgressSink.none<String>()
        none.report("anything")
        assertTrue(none.wanted)
        assertFalse(none.listens)
    }

    @Test
    fun aSinkMadeFromOneThatDoesNotListen_doesNotListenEither() {
        assertFalse(ProgressSink.none<Int>().from<String> { it.length }.listens)
        assertTrue(ProgressSink<Int> {}.from<String> { it.length }.listens)
    }

    @Test
    fun from_turnsEachReport_andIsWantedWhileTheTargetIs() {
        val reports = ArrayList<Int>()
        var wanted = true
        val target = object : ProgressSink<Int> {
            override fun report(value: Int) {
                reports += value
            }

            override val wanted: Boolean get() = wanted
        }
        val texts: ProgressSink<String> = target.from { it.length }
        texts.report("abc")
        texts.report("de")
        assertEquals(listOf(3, 2), reports)
        assertTrue(texts.wanted)
        wanted = false
        assertFalse(texts.wanted)
    }

    @Test
    fun aLambda_isASinkThatIsAlwaysWanted() {
        val reports = ArrayList<String>()
        val sink = ProgressSink<String> { reports += it }
        sink.report("one")
        assertEquals(listOf("one"), reports)
        assertTrue(sink.wanted)
        assertTrue(sink.listens)
    }
}
