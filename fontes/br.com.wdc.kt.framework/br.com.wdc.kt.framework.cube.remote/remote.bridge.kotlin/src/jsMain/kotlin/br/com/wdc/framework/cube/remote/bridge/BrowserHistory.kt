package br.com.wdc.framework.cube.remote.bridge

import kotlinx.browser.window

/**
 * The page's address in the browser's history. Each entry the bridge makes keeps, in `history.state.trail`, the
 * addresses of the entries before it, the first to the last, so an address that replaces as the application asked
 * finds how far back to go.
 */
internal object BrowserHistory {

    /** How many addresses before it an entry keeps: a replace goes back over no more entries than these. */
    private const val TRAIL_LIMIT = 32

    /**
     * The address the page is to be at once a step back it asked for lands (`history.go` goes later); `null` when
     * none is on its way. While one is, a newer address takes its place here, and is written when the step back lands.
     */
    private var steppingBackTo: String? = null

    /** The `popstate` listener installed by [listen]; `null` before. */
    private var listener: ((dynamic) -> Unit)? = null

    private fun trailOf(state: Any?): List<String> {
        val trail = state?.asDynamic()?.trail
        return if (js("Array").isArray(trail) as Boolean) trail.unsafeCast<Array<String>>().toList() else emptyList()
    }

    /** The place an address names: its text before the `?`, without the `#`. */
    private fun placeOf(hash: String): String = hash.substringBefore('?').removePrefix("#")

    /** The names in `uriReplaceUnder`: its strings when it is a list, none otherwise. */
    fun placesUnder(value: dynamic): Set<String> =
        if (js("Array").isArray(value) as Boolean) {
            value.unsafeCast<Array<Any?>>().filterIsInstance<String>().toSet()
        } else {
            emptySet()
        }

    /**
     * Shows [uri] as the page's address. The first one of the page and the answer to a Back or Forward take the place
     * of the browser's entry ([replace]): the first would otherwise leave behind the address the page was opened at,
     * which Back would revisit, and the answer to a Back is the entry the browser is on. Any other address is a new
     * entry, which keeps the addresses of the entries before it, the last 32; the address the page is at already,
     * none.
     *
     * An address that replaces as the application asked ([asked]: the places whose entries go too, `uriReplaceUnder`,
     * none for the current entry alone; `null` when it did not ask) takes the place of the current entry and of the
     * entries just before it under those places: it steps back to the entry before them when it is that address
     * (`history.go(-(n + 1))`), or else to the earliest of them (`history.go(-n)`), so Back from there does not come
     * to the entries left. While that step back is on its way, every address, marked or not, only becomes the one
     * written where it lands: none starts another step or makes an entry. [landed] ends it at its `popstate`, which
     * tells the host nothing. Whether the address changed.
     */
    fun showAddress(uri: String, replace: Boolean, asked: Set<String>?): Boolean {
        val hash = "#$uri"
        steppingBackTo?.let {
            steppingBackTo = hash
            return it != hash
        }
        if (window.location.hash == hash) return false
        val state = window.history.state
        if (replace && asked != null) {
            val trail = trailOf(state)
            val under = trail.asReversed().takeWhile { placeOf(it) in asked }.size
            if (trail.getOrNull(trail.size - 1 - under) == hash) {
                steppingBackTo = hash
                window.history.go(-(under + 1))
            } else if (under > 0) {
                steppingBackTo = hash
                window.history.go(-under)
            } else {
                window.history.replaceState(state, "", hash)
            }
        } else if (replace) {
            window.history.replaceState(state, "", hash)
        } else {
            val next = js("({})")
            next.trail = (trailOf(state) + window.location.hash).takeLast(TRAIL_LIMIT).toTypedArray()
            window.history.pushState(next, "", hash)
        }
        return true
    }

    /** Whether a step back [showAddress] asked for is on its way. */
    val steppingBack: Boolean get() = steppingBackTo != null

    /**
     * Whether this `popstate` ends a step back [showAddress] took: the newest address takes the place of the entry the
     * browser came to, when it is not that entry's already, and the host, which published it, is told nothing.
     * `popstate` comes with every move through the history, also between two entries of the same address, which
     * brings no `hashchange`; it comes before the `hashchange` of the same move, which then finds the page at its
     * address.
     */
    fun landed(): Boolean {
        val address = steppingBackTo ?: return false
        if (window.location.hash != address) window.history.replaceState(window.history.state, "", address)
        steppingBackTo = null
        return true
    }

    /** Ends each step back at its `popstate` ([landed]), and forgets one still on its way: the page starts again. */
    fun listen() {
        steppingBackTo = null
        if (listener != null) return
        val onPopState: (dynamic) -> Unit = { landed() }
        listener = onPopState
        window.addEventListener("popstate", onPopState)
    }
}
