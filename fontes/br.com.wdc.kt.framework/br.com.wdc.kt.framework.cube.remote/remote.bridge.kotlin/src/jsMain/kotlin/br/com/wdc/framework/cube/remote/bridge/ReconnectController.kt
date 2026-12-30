package br.com.wdc.framework.cube.remote.bridge

import kotlinx.browser.window

/**
 * Reconnects after the socket drops: waits `min(2000 · n, 120000)` ms before attempt n, counting down on the
 * browser's scope (`error`: `numAttempt`, `delay`, data only), which the browser view shows. The count starts again
 * only when the host answers past the handshake: a socket that opens, and closes again before that, counts.
 */
internal class ReconnectController(private val bridge: RemoteBridge) {

    /**
     * The session's socket address, read when a connection opens, once the session id is known: it carries only the
     * id's route, the part before the dot, which opens nothing; the handshake proves the session with the whole id.
     */
    val url: String get() = bridge.baseWebSocketUrl + "/dispatcher/" + routeOf(bridge.id)

    var count = 0
        private set
    private var delay = 0
    private var handler = 0

    /** The socket dropped: one more failed attempt, shown on the browser's scope, and the countdown to the next. */
    fun reconnect() {
        count++
        delay = minOf(2000 * count, 120_000)
        showError()
        if (handler == 0) handler = window.setInterval({ check() }, 1000)
    }

    fun check() {
        // a page that stopped does not come back by reconnecting: a timer armed before it stopped ends here
        if (bridge.outdated) {
            reset()
            return
        }
        if (bridge.viewMap[RemoteBridge.BROWSER_VSID] == null) {
            reset()
            return
        }
        // a socket is open: the attempts are counted until the host answers it past the handshake (a session it could
        // not make closes the socket after the handshake, and the next attempt waits longer)
        if (bridge.isConnected) {
            pause()
            return
        }
        if (delay > 0) delay = maxOf(0, delay - 1000)
        showError()
        if (delay <= 0) window.setTimeout({ bridge.ensureConnected() }, 16)
    }

    fun reset() {
        clearAttempt()
        count = 0
        delay = 0
        window.clearInterval(handler)
        handler = 0
    }

    /**
     * A socket opened: stops counting down, and keeps the count, since it may close again. The attempt stays on the
     * browser's scope, with no time left, until the handshake is answered ([connected]): until then the page takes no
     * event, and shows it.
     */
    fun pause() {
        delay = 0
        window.clearInterval(handler)
        handler = 0
        val browser = bridge.viewMap[RemoteBridge.BROWSER_VSID] ?: return
        val error = browser.scope.obj("error") ?: return
        if (error.int("delay") != 0) showError()
    }

    /** A handshake was answered: the page takes events again, and the attempt goes. The count stays. */
    fun connected() = clearAttempt()

    /** Takes the attempt off the browser view, and draws it again only when one was shown. */
    private fun clearAttempt() {
        bridge.viewMap[RemoteBridge.BROWSER_VSID]?.remove("error")
    }

    fun checkNow() {
        delay = 0
        check()
    }

    private fun showError() {
        val error: dynamic = js("({})")
        error.numAttempt = count
        error.delay = delay
        bridge.viewMap[RemoteBridge.BROWSER_VSID]?.set("error", error)
    }
}

/** The route of a session id: its part before the dot, which a socket's path and a download's address carry. */
internal fun routeOf(sessionId: String): String = sessionId.substringBefore('.')
