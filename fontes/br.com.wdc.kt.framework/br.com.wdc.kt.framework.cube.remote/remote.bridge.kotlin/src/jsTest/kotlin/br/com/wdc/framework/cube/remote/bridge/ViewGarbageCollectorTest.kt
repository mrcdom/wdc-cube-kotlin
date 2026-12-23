package br.com.wdc.framework.cube.remote.bridge

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ViewGarbageCollectorTest {

    private fun scope(vsid: String, label: String): dynamic {
        val scope: dynamic = js("({})")
        scope["#"] = vsid
        scope.label = label
        return scope
    }

    @Test
    fun aViewOnScreenTheHostLeftOutOfItsLiveViews_isDroppedOnceItLeavesTheScreen() {
        val bridge = RemoteBridge()
        bridge.applyScopes(arrayOf(scope("c0ffee000002:2", "row")))
        bridge.collector.mount("c0ffee000002:2")

        bridge.collector.active(emptyList())
        assertTrue("c0ffee000002:2" in bridge.viewMap)
        bridge.collector.mark(bridge.viewMap.getValue("c0ffee000002:2"))
        assertFalse("c0ffee000002:2" in bridge.viewMap)
    }

    @Test
    fun aViewOnScreenTheHostSentAgainAfterItsRelease_isKept_asOfASessionMadeAnew() {
        val bridge = RemoteBridge()
        bridge.applyScopes(arrayOf(scope("c0ffee000002:2", "old")))
        bridge.collector.mount("c0ffee000002:2")
        bridge.collector.released(listOf("c0ffee000002:2"))

        // the new session hands out the same id
        bridge.applyScopes(arrayOf(scope("c0ffee000002:2", "new")))
        bridge.collector.mark(bridge.viewMap.getValue("c0ffee000002:2"))
        assertTrue("c0ffee000002:2" in bridge.viewMap)
    }

    @Test
    fun aViewThatLeavesTheScreenWithoutBeingReleased_isKept_theHostMayShowItAgain() {
        val bridge = RemoteBridge()
        bridge.applyScopes(arrayOf(scope("c0ffee000002:2", "tab")))
        bridge.collector.mount("c0ffee000002:2")
        bridge.collector.mark(bridge.viewMap.getValue("c0ffee000002:2"))
        assertTrue("c0ffee000002:2" in bridge.viewMap)
    }
}
