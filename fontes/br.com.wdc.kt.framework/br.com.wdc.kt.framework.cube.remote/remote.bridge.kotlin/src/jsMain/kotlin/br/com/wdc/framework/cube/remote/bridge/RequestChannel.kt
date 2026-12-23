package br.com.wdc.framework.cube.remote.bridge

import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.CloseEvent
import org.w3c.dom.MessageEvent
import org.w3c.dom.WebSocket
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * The WebSocket exchange: the requests waiting for the host, by request id, sent in order and merged into one message
 * when the socket allows; each answer clears the requests it covers and brings the scopes. Also the keep-alive (event
 * 2 of the browser every 15 s, and when the page comes back into view) and the browser's `submitting` flag (after 200
 * ms of waiting for the user's own request, up to 15 s).
 */
internal class RequestChannel(private val bridge: RemoteBridge) {

    private companion object {
        const val KEEP_ALIVE_INTERVAL = 15_000
        const val CLOSE_SESSION_INVALID = 4001.toShort()

        /** The close code of a host that does not speak this page's version: the page is out of date. */
        const val CLOSE_UNSUPPORTED_PROTOCOL = 4002.toShort()

        /** The close code of a socket another one took the session from: the page stops. */
        const val CLOSE_SESSION_REPLACED = 4004.toShort()

        /** The longest a message is held while the loads its screen waits for are on their way. */
        const val HOLD_MS = 1_000
    }

    /**
     * The messages held since one that followed a step of the user's and said more is coming (`"pending": true`
     * with a `uri`), in the order they came; `null` when nothing is held. They are drawn together when one comes that does not say
     * so, or after [HOLD_MS]: the user sees the screen they were on, then the new one with its data.
     */
    private var held: MutableList<dynamic>? = null
    private var holdTimer = 0

    private var socket: WebSocket? = null
    private val requests = HashMap<Int, dynamic>()
    private var lastSentRequestId = -1
    private var requestCount = 0
    private var lastProcessedId = -1

    /** The request of the last Back or Forward whose answer has not been drawn; `null` when none waits. */
    private var historyRequestId: Int? = null

    /** The request just submitted is a Back or Forward of the browser's: its answer gives the entry the browser is at. */
    fun historyRequested() {
        historyRequestId = requestCount - 1
    }
    private var keepAliveHandler = 0
    private var pendingKeepAlive = 0
    private var submittingTimer = 0
    private var submittingTimeout = 0
    private val userRequestIds = HashSet<Int>()

    /**
     * The step of the user's each message came in (`in`, `ends`), by message: taken as it arrives, read when it is
     * drawn, which a hold may delay.
     */
    private val steps: dynamic = js("new WeakMap()")

    /** The running step has made a new entry in the browser's history: its later addresses take the place of it. */
    private var stepAddressShown = false

    /**
     * Whether the hello (with the handshake's `clientKey`) went out on the current socket, and whether the host answered
     * it. Requests wait for the answer, which says up to which request the host already ran: sent before it, they
     * could reach a host that has not taken the handshake. The host runs a request once, so one sent again is harmless.
     */
    private var helloSent = false
    private var helloAnswered = false

    /**
     * Whether the host answered a handshake of this page, on any of its sockets. Until then none of the page's requests
     * went out, so the host has run none: the handshake says the page is new (`newPage`), and the host counts requests
     * from the start — it may hold the count of the page before, when a reload kept the session. After it, the page
     * says it is not new, even if it still saw no request answered: the ones it sent on a socket that dropped may
     * have run, and the host answers with the last one that did.
     */
    private var pageAnswered = false

    /** The last message going out: each waits for the one before it, and for its secrets to be ciphered. */
    private var sending: Job? = null

    /**
     * What the page keeps, ciphered, for the first message after the handshake that was answered: the host starts the
     * session with it (a sign-in kept from an earlier visit). `null` once it went, or with no handshake answered.
     */
    private var storageForTheHost: Deferred<dynamic>? = null

    /** The last of what the host changed in the page's storage: each is kept after the one before it. */
    private var keeping: Job? = null

    init {
        // a page shown again checks its connection at once (a focus alone is no sign the page was away, as in Java)
        val onShown: (dynamic) -> Unit = { if (!document.asDynamic().hidden.unsafeCast<Boolean>()) keepAliveNow() }
        document.addEventListener("visibilitychange", onShown)
    }

    /** Queues the form data of [formMap] with the event `<vsid>:<eventId>` and sends what the socket allows. */
    fun submit(formMap: dynamic, vsid: String, eventId: Int, silent: Boolean) {
        cancelPendingKeepAlive()
        val requestId = requestCount++
        formMap.requestId = requestId
        if (formMap.event == undefined) formMap.event = arrayOf<String>()
        formMap.event.push("$vsid:$eventId")
        requests[requestId] = formMap
        if (!silent) userRequestIds += requestId
        resetKeepAliveTimer()
        flush()
    }

    /** Sends, as one message, every request not sent yet. */
    fun flush() {
        val ws = socket ?: return
        if (ws.readyState != WebSocket.OPEN || !helloAnswered) return

        // the first message after the handshake goes even with nothing queued: it brings what the page keeps
        if (storageForTheHost != null && lastSentRequestId + 1 >= requestCount) {
            bridge.keepAlive()
            return
        }

        val message: dynamic = js("({ event: [] })")
        var hasData = false
        for (i in lastSentRequestId + 1 until requestCount) {
            val item = requests[i] ?: continue
            for (key in js("Object.keys")(item).unsafeCast<Array<String>>()) {
                val value = item[key]
                if (value == null || value == undefined || key == "requestId") continue
                if (key == "event") {
                    for (event in value.unsafeCast<Array<String>>()) message.event.push(event)
                } else {
                    if (message[key] == undefined) message[key] = js("({})")
                    js("Object.assign")(message[key], value)
                }
            }
            message.requestId = i
            lastSentRequestId = i
            hasData = true
        }

        if (hasData) {
            val storage = storageForTheHost
            storageForTheHost = null
            send(ws, message, storage)
            if (userRequestIds.isNotEmpty()) setSubmitting(true)
        }
    }

    /**
     * Sends [message] on [ws] after the messages before it, with its secrets ciphered with that socket's key, and with
     * what the page keeps when [storage] says so. If the socket is gone by then, it is not sent: its requests stay
     * queued, and go again after the next handshake, which brings the storage again.
     */
    @OptIn(DelicateCoroutinesApi::class)
    private fun send(ws: WebSocket, message: dynamic, storage: Deferred<dynamic>? = null) {
        val before = sending
        sending = GlobalScope.launch {
            before?.join()
            try {
                if (storage != null) {
                    val kept = storage.await()
                    if (kept != null) message.storage = kept
                }
                for (key in js("Object.keys")(message).unsafeCast<Array<String>>()) {
                    if (key == "event" || key == "requestId" || key == "storage") continue
                    val fields = message[key]
                    for (name in js("Object.keys")(fields).unsafeCast<Array<String>>()) {
                        val value: Any? = fields[name]
                        if (value is SecretValue) fields[name] = bridge.dataSecurity.b64Cipher(value.text)
                    }
                }
                if (socket === ws && ws.readyState == WebSocket.OPEN) ws.send(JSON.stringify(message))
            } catch (e: Throwable) {
                console.error("Remote bridge: a request could not be sent", e)
            }
        }
    }

    /** Opens the socket to [url], unless it is open or opening. */
    @OptIn(DelicateCoroutinesApi::class)
    fun open(url: String) {
        // a page that stopped opens no socket: the host already told it it cannot go on
        if (bridge.outdated) return
        socket?.let { if (it.readyState == WebSocket.OPEN || it.readyState == WebSocket.CONNECTING) return }

        val ws = WebSocket(url, arrayOf("wdc"))
        socket = ws

        // the browser may tell the end of a socket twice — an error, then the close: it ends once
        var ended = false
        fun disconnected(cause: Any?) {
            if (ended) return
            ended = true
            // the end of a socket another one replaced says nothing of the connection
            if (socket != null && socket !== ws) return
            drawHeld()
            socket = null
            storageForTheHost = null
            bridge.isConnected = false
            stopKeepAliveChecks()
            userRequestIds.clear()
            // the step that ran ends here: its requests go again, and their answers make no step of their own
            stepAddressShown = false
            setSubmitting(false)
            // an out-of-date page does not come back by reconnecting
            if (!bridge.outdated) bridge.reconnect.reconnect(cause)
        }

        helloSent = false
        helloAnswered = false
        ws.onopen = {
            bridge.isConnected = true
            initKeepAliveChecks()
            keepAliveNow()
            // the hello goes first, with this connection's public key: the host answers with its own
            GlobalScope.launch {
                val clientKey = try {
                    bridge.dataSecurity.startHandshake()
                } catch (e: Throwable) {
                    // no key pair, so no handshake a host takes, and trying again fails the same way (a page on plain
                    // HTTP has a key pair too, from the pure JavaScript cryptography): stop, and tell the user why
                    console.warn("Remote bridge: the key pair of the handshake could not be made", e)
                    bridge.markInsecure()
                    ws.close()
                    return@launch
                }
                if (socket === ws && ws.readyState == WebSocket.OPEN) {
                    val hello: dynamic = js("({})")
                    hello.requestId = lastProcessedId
                    hello.newPage = !pageAnswered
                    hello.path = bridge.path
                    hello.clientKey = clientKey
                    hello.protocol = RemoteBridge.PROTOCOL_VERSION
                    ws.send(JSON.stringify(hello))
                    // the queued requests go with the answer: the host says there which ones it already has
                    helloSent = true
                }
            }
        }
        ws.onerror = { disconnected(it) }
        ws.onclose = { event ->
            // what this socket brought and was held is drawn; a socket another one replaced holds nothing of it
            if (socket == null || socket === ws) drawHeld()
            val code = (event as CloseEvent).code
            // only the current socket's: a socket this page already let go of says nothing about the session it has now
            if (code == CLOSE_SESSION_INVALID && socket === ws) {
                // the host does not know this session: a new page, with the session the host plants with it
                bridge.sessionInvalid()
            } else {
                // another connection took the session over (another tab with the same id): this page stops. A
                // socket this page itself replaced is not told so
                if (code == CLOSE_SESSION_REPLACED && socket === ws) bridge.markTakenOver()
                // the host does not speak this page's version: out of date, also when the answer that said so was lost
                if (code == CLOSE_UNSUPPORTED_PROTOCOL && socket === ws && !bridge.outdated) bridge.markOutdated()
                disconnected(event)
            }
        }
        // a message of a socket this page already replaced says nothing about the one it has now: taken for its
        // handshake's answer, it would open the queue before the host answered
        ws.onmessage = { event ->
            if (socket === ws) {
                val response = parsedHostMessage((event as MessageEvent).data as String)
                if (response != null) receive(response)
            }
        }
    }


    private fun receive(response: dynamic) {
        // the connection is back once the host answers past the handshake: the answer to the hello comes before the
        // session is made, and a session the host could not make closes the socket after it (1011)
        if (bridge.reconnect.count > 0 && response.serverKey == null) bridge.reconnect.reset()

        // the host does not speak this client's version (`protocols` says which it does): the page is out of date
        if (response.error == "unsupported-protocol") {
            console.warn("Remote bridge: the host speaks protocol ${JSON.stringify(response.protocols)}, this page ${RemoteBridge.PROTOCOL_VERSION}")
            bridge.markOutdated()
            stopKeepAliveChecks()
            setSubmitting(false)
            socket?.close()
            return
        }

        // the first message on the socket answers the hello: one that is no such answer (no key, another version, no
        // id) comes from no host this page can talk to, and the socket goes, as in the Java framework's bridges
        if (helloSent && !helloAnswered && (jsTypeOf(response.serverKey) != "string" ||
                response.protocol != RemoteBridge.PROTOCOL_VERSION || jsTypeOf(response.requestId) != "number")) {
            console.warn("Remote bridge: an answer to the handshake was expected, not ${JSON.stringify(response)}")
            socket?.close()
            return
        }

        val serverKey = response.serverKey
        if (serverKey != null && serverKey != undefined) {
            val handshake = GlobalScope.launch {
                try {
                    bridge.dataSecurity.completeHandshake(serverKey as String, bridge.id)
                } catch (e: Throwable) {
                    console.error("Remote bridge: the handshake failed", e)
                }
            }
            // the first message after the handshake brings what the page keeps, ciphered with the new key
            storageForTheHost = GlobalScope.async {
                handshake.join()
                try {
                    bridge.storageForTheHost()
                } catch (e: Throwable) {
                    console.error("Remote bridge: the storage goes without its values", e)
                    null
                }
            }
        }

        // the first message on this socket answers the hello: the requests that waited can go
        val helloAnswer = helloSent && !helloAnswered
        if (helloAnswer) {
            helloAnswered = true
            pageAnswered = true
            bridge.sessionAccepted()
        }

        val requestId = (response.requestId as Number).toInt()
        // the answer to the hello says the last request the host ran: the ones after it go again
        if (helloAnswer) {
            lastSentRequestId = requestId
            // the host ran, under this session, requests this page did not make (another page's): this page numbers
            // its next one after them, or the host would take it for one already run
            if (requestId >= requestCount) requestCount = requestId + 1
        }
        // the step of the user's it came in: `in` while one runs (an action's progress), `ends` for the message that
        // answers it (each request of the user's is a step); taken before its answered requests are dropped, read
        // when it is drawn
        if (userRequestIds.isNotEmpty()) steps.set(response, if (userRequestIds.min() <= requestId) "ends" else "in")
        for (i in lastProcessedId + 1..requestId) {
            requests.remove(i)
            userRequestIds -= i
            lastProcessedId = i
        }

        hold(response)

        // what the host changed in the page's storage: deciphered with this connection's key, kept in order
        val storage = response.storage
        if (storage != null && storage != undefined && jsTypeOf(storage) == "object") {
            val entries = bridge.decipherStorage(storage)
            val before = keeping
            keeping = GlobalScope.launch {
                before?.join()
                try {
                    bridge.keep(entries)
                } catch (e: Throwable) {
                    console.error("Remote bridge: what the host kept could not be kept", e)
                }
            }
        }

        flush()
        // a held screen stays busy: the user does not act on a screen whose data is still coming
        setSubmitting(userRequestIds.isNotEmpty() || held != null)
    }

    /**
     * Draws [response], or holds it: a message that follows a step of the user's (the host sends `uri` with it) and
     * says more is coming is held, with the ones after it, until one does not say so or [HOLD_MS] pass. Which loads
     * the screen waits for is the presenter's to say: one that only completes the screen is not counted, and does not
     * make the host say so (`Delivery.complementary`).
     */
    private fun hold(response: dynamic) {
        val pending = response.pending == true
        val waiting = held
        if (waiting != null) {
            waiting.add(response)
            if (!pending) drawHeld()
            return
        }
        val uri = response.uri
        if (pending && uri != null && uri != undefined) {
            held = mutableListOf(response)
            holdTimer = window.setTimeout({ drawHeld() }, HOLD_MS)
            return
        }
        draw(response)
    }

    /**
     * Shows [uri] as the page's address. The first one of the page and the answer to a Back or Forward take the place
     * of the browser's entry ([replace]): the first would otherwise leave behind the address the page was opened at,
     * which Back would revisit, and the answer to a Back is the entry the browser is on. Any other address is a new
     * entry; the address the page is at already, none. Whether the address changed.
     */
    private fun showAddress(uri: String, replace: Boolean): Boolean {
        val hash = "#$uri"
        if (window.location.hash == hash) return false
        if (replace) window.history.replaceState(null, "", hash) else window.history.pushState(null, "", hash)
        return true
    }

    /** Draws what is held, in the order it came. */
    private fun drawHeld() {
        val waiting = held ?: return
        held = null
        window.clearTimeout(holdTimer)
        waiting.forEach { draw(it) }
        setSubmitting(userRequestIds.isNotEmpty())
    }

    private fun draw(response: dynamic) {
        val uri = response.uri
        val back = historyRequestId
        val answered = response.requestId as? Number
        // while a Back or Forward waits for its answer, the browser is at the entry the user went to: an address from
        // before that answer (the one the answer to a handshake brings) changes nothing
        if (uri != null && uri != undefined && (back == null || (answered != null && answered.toInt() >= back))) {
            bridge.path = uri as String
            // the page's first address, and the answer to a Back, take the place of the browser's entry; so does every
            // address of a step after the one that made its entry (an action's progress, and then its answer): one
            // entry per step of the user's
            val step = steps.get(response) as? String
            val replace = back != null || bridge.firstAddressDue || (step != null && stepAddressShown)
            if (showAddress(uri, replace) && step != null) stepAddressShown = true
            bridge.firstAddressDue = false
            historyRequestId = null
        }
        if (steps.get(response) == "ends") stepAddressShown = false
        if (response.scopes != undefined) bridge.applyScopes(response.scopes.unsafeCast<Array<dynamic>>())
        // after the scopes that let go of them
        if (response.releasedViews != undefined) {
            bridge.collector.released(response.releasedViews.unsafeCast<Array<String>>().toList())
        }
        if (response.activeViews != undefined) {
            bridge.collector.active(response.activeViews.unsafeCast<Array<String>>().toList())
        }
    }

    private fun initKeepAliveChecks() {
        stopKeepAliveChecks()
        keepAliveHandler = window.setTimeout({ keepAlive() }, KEEP_ALIVE_INTERVAL)
    }

    private fun stopKeepAliveChecks() {
        window.clearTimeout(keepAliveHandler)
        keepAliveHandler = 0
    }

    private fun keepAliveNow() {
        cancelPendingKeepAlive()
        if (socket?.readyState == WebSocket.OPEN) {
            pendingKeepAlive = window.setTimeout({
                pendingKeepAlive = 0
                bridge.keepAlive()
            }, 80)
        }
    }

    private fun cancelPendingKeepAlive() {
        if (pendingKeepAlive != 0) {
            window.clearTimeout(pendingKeepAlive)
            pendingKeepAlive = 0
        }
    }

    private fun resetKeepAliveTimer() {
        if (keepAliveHandler != 0) {
            stopKeepAliveChecks()
            keepAliveHandler = window.setTimeout({ keepAlive() }, KEEP_ALIVE_INTERVAL)
        }
    }

    private fun keepAlive() {
        stopKeepAliveChecks()
        keepAliveNow()
        keepAliveHandler = window.setTimeout({ keepAlive() }, KEEP_ALIVE_INTERVAL)
    }

    /**
     * The page stopped: no more keep-alives, no request of the user's on its way, and the activity indicator down, its
     * timers too, so that none raises it over the stop's alert.
     */
    internal fun halt() {
        stopKeepAliveChecks()
        cancelPendingKeepAlive()
        userRequestIds.clear()
        setSubmitting(false)
    }

    private fun setSubmitting(value: Boolean) {
        if (value) {
            if (submittingTimer == 0) {
                submittingTimer = window.setTimeout({
                    submittingTimer = 0
                    applySubmitting(true)
                }, 200)
            }
            if (submittingTimeout == 0) {
                submittingTimeout = window.setTimeout({
                    submittingTimeout = 0
                    setSubmitting(false)
                }, 15_000)
            }
        } else {
            window.clearTimeout(submittingTimer)
            submittingTimer = 0
            window.clearTimeout(submittingTimeout)
            submittingTimeout = 0
            applySubmitting(false)
        }
    }

    private fun applySubmitting(value: Boolean) {
        val browser = bridge.viewMap[RemoteBridge.BROWSER_VSID] ?: return
        if (browser.scope.boolean("submitting") != value) browser.set("submitting", value)
    }
}

/**
 * The host's message, or `null` for one that is none of the protocol's, discarded as the host discards one: text that
 * is no JSON (with a warning in the console), or JSON that is no object.
 */
internal fun parsedHostMessage(text: String): dynamic {
    val value: dynamic = try {
        JSON.parse<dynamic>(text)
    } catch (e: Throwable) {
        console.warn("A message that is no JSON was discarded", e)
        return null
    }
    return if (value == null || jsTypeOf(value) != "object" || js("Array").isArray(value) as Boolean) null else value
}
