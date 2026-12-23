package br.com.wdc.framework.cube.remote.bridge

/**
 * Lets go of the bindings of the views the host released, as the Java framework's bridges do: the host is the one
 * authority on which views exist. A view it released (`releasedViews`, or left out of the `activeViews` after a
 * reconnect) goes at once, or, if it is on screen, as soon as it leaves the screen. A view that leaves the screen
 * without being released stays: the host may still send it, and show it again.
 */
internal class ViewGarbageCollector(private val bridge: RemoteBridge) {

    /** The views on screen now. */
    private val mounted = HashSet<String>()

    /** The views the host let go of while still on screen: dropped when they leave it. */
    private val releasedByHost = HashSet<String>()

    fun mount(vsid: String) {
        mounted += vsid
    }

    /** The host let go of these views: each goes now, or when it leaves the screen. */
    fun released(vsids: List<String>) {
        for (vsid in vsids) {
            // the browser's view is the page's own: it lives as long as the page
            if (vsid == RemoteBridge.BROWSER_VSID) continue
            if (vsid in mounted) releasedByHost += vsid else collect(vsid)
        }
    }

    /**
     * The views the host still has (`activeViews`), sent once after a reconnect. A view it does not list was released
     * while the socket was down, and its `releasedViews` was lost with that socket: it is treated as released now.
     */
    fun active(vsids: List<String>) {
        val alive = vsids.toHashSet()
        released(bridge.viewMap.keys.filter { it != RemoteBridge.BROWSER_VSID && it !in alive })
    }

    /**
     * The host sent this view: it is alive, whatever it said before. A session made anew under the page's id hands out
     * the ids of the one it replaces, and a view released by the old one may come back from the new one.
     */
    fun sent(vsid: String) {
        releasedByHost -= vsid
    }

    /** The view left the screen: dropped now if the host released it. */
    fun mark(binding: ViewBinding) {
        val vsid = binding.vsid
        mounted -= vsid
        if (vsid in releasedByHost) collect(vsid)
    }

    private fun collect(vsid: String) {
        bridge.viewMap.remove(vsid)
        releasedByHost -= vsid
    }
}
