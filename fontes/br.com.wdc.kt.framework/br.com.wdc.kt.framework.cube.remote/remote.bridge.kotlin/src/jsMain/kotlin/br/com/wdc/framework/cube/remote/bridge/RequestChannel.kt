package br.com.wdc.framework.cube.remote.bridge

import br.com.wdc.framework.commons.locale.ClientLocale
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.CloseEvent
import org.w3c.dom.WebSocket
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The WebSocket exchange: the requests waiting for the host, by request id, sent in order and merged into one message
 * when the socket allows; each answer, when it is drawn, clears the requests it covers and brings the scopes. Two
 * queues keep the order: the incoming messages are handled one at a time (the handshake's answer is asynchronous), and
 * the outgoing ones go one flush at a time (ciphering a secret is asynchronous). Also the keep-alive (event 2 of the
 * browser every 15 s once the handshake is answered, and when the page comes back into view) and the browser's
 * `submitting` flag (after 200 ms of waiting for the user's own request, up to 15 s).
 */
@OptIn(DelicateCoroutinesApi::class)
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
     * with a `uri`), in the order they came; `null` when nothing is held. They are drawn together when one comes that
     * does not say so, or after [HOLD_MS]: the user sees the screen they were on, then the new one with its data.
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

    /**
     * Whether the page is not connected: from the moment its socket drops until a handshake is answered, once one of
     * its handshakes was answered. Meanwhile the page takes no event of its views ([RemoteBridge.submit]), and the
     * browser's scope shows the attempt (`error`). A page whose handshake was never answered is not down: it has no
     * view of the host's yet, and its start waits for the connection.
     */
    var down = false
        private set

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

    /**
     * What each message changed in the page's storage, its values being deciphered with the key of the connection it
     * came on, taken as it arrives: a hold may draw it after that connection is gone.
     */
    private val storageDeltas: dynamic = js("new WeakMap()")

    /** The running step has made a new entry in the browser's history: its later addresses take the place of it. */
    private var stepAddressShown = false

    /**
     * Whether the host answered a handshake of this page, on any of its sockets. Until then none of the page's requests
     * went out, so the host has run none: the handshake says the page is new (`newPage`), and the host counts requests
     * from the start — it may hold the count of the page before, when a reload kept the session. After it, the page
     * says it is not new, even if it still saw no request answered: the ones it sent on a socket that dropped may
     * have run, and the host answers with the last one that did.
     */
    private var pageAnswered = false

    /** The connection is open and waits for the host's answer to its handshake: nothing else may go out. */
    private var handshaking = false

    /**
     * The first message after the handshake's answer has not gone out yet: it goes at once, with the requests that
     * waited or a keep-alive, and carries what the page keeps (`storage`).
     */
    private var firstMessageDue = false

    /**
     * The language and time zone the last message told, as `language|timeZone`, on this connection; `null` before the
     * first message after the handshake, which always tells them.
     */
    private var localeSent: String? = null

    /** The last incoming message being handled: each is handled after the one before it. */
    private var inbox: Job? = null

    /** The last flush going out: each goes after the one before it. */
    private var outbox: Job? = null

    init {
        // a page shown again checks its connection at once (a focus alone is no sign the page was away)
        val onShown: (dynamic) -> Unit = {
            if (!document.asDynamic().hidden.unsafeCast<Boolean>() && isReady()) keepAliveNow()
        }
        document.addEventListener("visibilitychange", onShown)
    }

    /** Waits until the messages that came so far are handled. */
    internal suspend fun whenIdle() {
        inbox?.join()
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

    /** Sends what waits, after any flush still going out: the requests go in order. */
    fun flush() {
        val before = outbox
        outbox = GlobalScope.launch {
            before?.join()
            try {
                flushNow()
            } catch (e: Throwable) {
                console.error("Remote bridge: a request could not be sent", e)
            }
        }
    }

    /** Sends, as one message, every request not sent yet. */
    private suspend fun flushNow() {
        val ws = socket ?: return
        if (!isReady()) return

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
            hasData = true
        }

        if (!hasData) {
            // the first message after the handshake goes even with nothing queued: it brings what the page keeps
            if (firstMessageDue) bridge.keepAlive()
            return
        }

        // secrets ciphered now, with the key of the connection they go on
        cipherSecrets(message)
        var storage: dynamic = null
        if (firstMessageDue) {
            storage = try {
                bridge.storageForTheHost()
            } catch (e: Throwable) {
                console.error("Remote bridge: the first message goes without the storage", e)
                null
            }
        }
        // the connection changed meanwhile: the next one's handshake sends these again
        if (socket !== ws || !isReady()) return
        lastSentRequestId = (message.requestId as Number).toInt()
        if (firstMessageDue) {
            firstMessageDue = false
            localeSent = null
            if (storage != null && storage != undefined) message.storage = storage
        }
        addLocale(message)
        ws.send(JSON.stringify(message))
        if (userRequestIds.isNotEmpty()) startSubmitting()
    }

    /**
     * Tells the host the page's language and time zone in the first message after the handshake, and again when either
     * changed since the last message told them; values the page does not know are left out, and so is the field.
     */
    private fun addLocale(message: dynamic) {
        val told = try {
            bridge.locale()
        } catch (e: Throwable) {
            console.error("Remote bridge: the page's locale could not be read", e)
            ClientLocale.UNKNOWN
        }
        val key = (told.language ?: "") + "|" + (told.timeZone ?: "")
        if (key == localeSent) return
        localeSent = key
        if (key == "|") return
        val locale: dynamic = js("({})")
        told.language?.let { locale.language = it }
        told.timeZone?.let { locale.timeZone = it }
        message.locale = locale
    }

    /** Ciphers, in place, each secret value of the message's form data with the current connection's key. */
    private suspend fun cipherSecrets(message: dynamic) {
        for (key in js("Object.keys")(message).unsafeCast<Array<String>>()) {
            if (key == "event" || key == "requestId") continue
            val fields = message[key]
            for (name in js("Object.keys")(fields).unsafeCast<Array<String>>()) {
                val value: Any? = fields[name]
                if (value is SecretValue) fields[name] = bridge.dataSecurity.b64Cipher(value.text)
            }
        }
    }

    /** The connection is open and its handshake is done. */
    private fun isReady() = socket?.readyState == WebSocket.OPEN && !handshaking && !bridge.outdated

    /** Opens the socket to [url], unless it is open or opening. */
    fun open(url: String) {
        // a page that stopped opens no socket: the host already told it it cannot go on
        if (bridge.outdated) return
        socket?.let { if (it.readyState == WebSocket.OPEN || it.readyState == WebSocket.CONNECTING) return }

        val ws = WebSocket(url, arrayOf("wdc"))
        socket = ws

        // the browser may tell the end of a socket twice — an error, then the close: it ends once
        var ended = false
        fun disconnected() {
            if (ended || socket !== ws) return
            ended = true
            socket = null
            handshaking = false
            firstMessageDue = false
            goDown()
            bridge.isConnected = false
            // what is held came on this connection, which the host counts as delivered: it is drawn, its storage and
            // its answered requests included (a reattached session then sends every scope whole again)
            releaseHeldLater(held)
            stopKeepAliveChecks()
            userRequestIds.clear()
            // the step that ran ends here: its requests go again, and their answers make no step of their own
            stepAddressShown = false
            stopSubmitting()
            // an out-of-date page does not come back by reconnecting
            if (!bridge.outdated) bridge.reconnect.reconnect()
        }

        ws.onopen = {
            bridge.isConnected = true
            handshaking = true
            firstMessageDue = false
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
                if (socket !== ws || ws.readyState != WebSocket.OPEN) return@launch
                val hello: dynamic = js("({})")
                hello.requestId = lastProcessedId
                hello.newPage = !pageAnswered
                hello.path = bridge.path
                hello.clientKey = clientKey
                hello.appId = bridge.id
                hello.protocol = RemoteBridge.PROTOCOL_VERSION
                try {
                    ws.send(JSON.stringify(hello))
                } catch (e: Throwable) {
                    // the hello could not be sent (the socket closed meanwhile): not the page's fault, the next
                    // connection tries again
                    console.warn("Remote bridge: the hello could not be sent", e)
                    ws.close()
                }
            }
        }
        ws.onerror = { disconnected() }
        fun closed(event: CloseEvent) {
            // a socket this page already let go of: what the host says on it is about no session it has now
            if (socket !== ws) return
            when (event.code) {
                CLOSE_SESSION_REPLACED -> {
                    // another tab or window took the session over: stop, and do not reconnect, which would take it back
                    bridge.markTakenOver()
                    disconnected()
                }
                CLOSE_SESSION_INVALID -> {
                    // the host does not know the session: the page reloads, to take another, or stops when refused
                    // again
                    bridge.sessionInvalid()
                    if (bridge.outdated) {
                        disconnected()
                    } else {
                        // ends as any other connection does, but the page reloads instead of reconnecting
                        ended = true
                        socket = null
                        handshaking = false
                        firstMessageDue = false
                        goDown()
                        bridge.isConnected = false
                        releaseHeldLater(held)
                        stopKeepAliveChecks()
                        stepAddressShown = false
                        stopSubmitting()
                        userRequestIds.clear()
                    }
                }
                CLOSE_UNSUPPORTED_PROTOCOL -> {
                    // the host does not speak this page's version: out of date, also when the answer that said so was
                    // lost
                    bridge.markOutdated()
                    disconnected()
                }
                else -> disconnected()
            }
        }
        ws.onclose = { event -> closed(event as CloseEvent) }
        ws.onmessage = { event ->
            val data = event.data as String
            val before = inbox
            inbox = GlobalScope.launch {
                before?.join()
                try {
                    if (socket === ws) handleMessage(ws, data)
                } catch (e: Throwable) {
                    console.error("Remote bridge: a message of the host could not be handled", e)
                }
            }
        }
    }

    /**
     * The socket dropped: a page that was answered is down, and what its views set for an event that has not gone is
     * dropped, so that nothing the user did before the drop goes with an event after it.
     */
    private fun goDown() {
        if (!pageAnswered) return
        down = true
        bridge.dropForm()
    }

    /**
     * The answer to the handshake: the connection's key, and the last request the host ran — the queue drops what it
     * answered and sends the rest again, in the first message, which goes at once. The rest of it (an address, scopes)
     * is drawn as in any message. Whether the answer is this connection's.
     */
    private suspend fun handleHandshakeAnswer(ws: WebSocket, answer: dynamic): Boolean {
        if (jsTypeOf(answer.serverKey) != "string" || answer.protocol != RemoteBridge.PROTOCOL_VERSION ||
            jsTypeOf(answer.requestId) != "number"
        ) {
            error("an answer to the handshake was expected, not ${JSON.stringify(answer)}")
        }
        // a newer connection began its handshake meanwhile: this answer is for no connection
        if (!bridge.dataSecurity.completeHandshake(answer.serverKey as String, bridge.id)) return false
        if (socket !== ws) return false
        bridge.sessionAccepted()
        handshaking = false
        down = false
        // the page takes events again: the attempt it showed goes with it (the count stays until the host answers past
        // the handshake)
        bridge.reconnect.connected()
        pageAnswered = true

        val answered = (answer.requestId as Number).toInt()
        dropAnswered(answered)
        lastSentRequestId = maxOf(answered, lastProcessedId)
        // the host ran, under this session id, requests this page did not make (another page's): this page numbers its
        // next one after them, or the host would take it for one it already ran
        if (answered >= requestCount) requestCount = answered + 1

        firstMessageDue = true
        initKeepAliveChecks()
        return true
    }

    private suspend fun handleMessage(ws: WebSocket, data: String) {
        val response = parsedHostMessage(data) ?: return

        // the host does not speak this page's version (`protocols` says which it does): the page is out of date
        if (response.error == "unsupported-protocol") {
            console.warn("Remote bridge: the host speaks protocol ${JSON.stringify(response.protocols)}, this page ${RemoteBridge.PROTOCOL_VERSION}")
            bridge.markOutdated()
            ws.close()
            return
        }

        if (handshaking) {
            try {
                if (!handleHandshakeAnswer(ws, response)) return
            } catch (e: Throwable) {
                // one that is no such answer (no key, another version, no id) comes from no host this page can talk to
                console.warn("Remote bridge: ${e.message}")
                ws.close()
                return
            }
            // the first message goes at once, also while what the answer draws is held
            flush()
        } else if (bridge.reconnect.count > 0) {
            // the connection is back once the host answers past the handshake: a session it could not make closes the
            // socket right after the handshake's answer (1011), and the next attempt waits longer
            bridge.reconnect.reset()
        }

        val fileRequests = response.fileRequests
        if (fileRequests != null && fileRequests != undefined && js("Array").isArray(fileRequests) == true) {
            // the presenter waits for these, and its answer for it: they go now, not when the message is drawn
            val requests = fileRequests.unsafeCast<Array<dynamic>>().toList()
            if (requests.isNotEmpty()) {
                bridge.clientFiles.answer(requests) { frame ->
                    if (socket !== ws || ws.readyState != WebSocket.OPEN) {
                        false
                    } else {
                        ws.send(frame)
                        true
                    }
                }
            }
        }

        if (userRequestIds.isNotEmpty() && jsTypeOf(response.requestId) == "number") {
            steps.set(response, if (userRequestIds.min() <= (response.requestId as Number).toInt()) "ends" else "in")
        }
        val storage = response.storage
        if (storage != null && storage != undefined && jsTypeOf(storage) == "object") {
            storageDeltas.set(response, bridge.decipherStorage(storage))
        }

        val waiting = held
        if (waiting != null) {
            waiting.add(response)
            if (response.pending != true) releaseHeld()
            return
        }
        val uri = response.uri
        if (response.pending == true && uri != null && uri != undefined) {
            // a navigation whose loads are still on their way: the screen the user is on stays until they are
            // answered, and stays busy: the user does not act on a screen whose data is still coming. Which loads the
            // screen waits for is the presenter's to say (`Delivery.complementary`)
            val holding = mutableListOf(response)
            held = holding
            holdTimer = window.setTimeout({ releaseHeldLater(holding) }, HOLD_MS)
            startSubmitting()
            return
        }

        applyMessages(listOf(response))
    }

    /** Draws the messages held, in order, in one drawing. */
    private suspend fun releaseHeld() {
        val waiting = held ?: return
        held = null
        window.clearTimeout(holdTimer)
        holdTimer = 0
        applyMessages(waiting)
    }

    /** Releases [holding], after the messages already on their way in, unless it was released meanwhile. */
    private fun releaseHeldLater(holding: List<dynamic>?) {
        if (holding == null) return
        val before = inbox
        inbox = GlobalScope.launch {
            before?.join()
            try {
                if (held === holding) releaseHeld()
            } catch (e: Throwable) {
                console.error("Remote bridge: what was held could not be drawn", e)
            }
        }
    }

    /** Draws the host's messages, in order; then keeps what they changed in the page's storage, in the same order. */
    private suspend fun applyMessages(responses: List<dynamic>) {
        val entries = responses.flatMap { (storageDeltas.get(it) as? List<StorageEntry>) ?: emptyList() }
        responses.forEach { draw(it) }
        try {
            bridge.keep(entries)
        } catch (e: Throwable) {
            console.error("Remote bridge: what the host kept could not be kept", e)
        }
        flush()
        if (userRequestIds.isNotEmpty()) startSubmitting() else stopSubmitting()
    }

    /** The queue drops the requests the host says it ran, up to [requestId]. */
    private fun dropAnswered(requestId: Int) {
        for (i in lastProcessedId + 1..requestId) {
            requests.remove(i)
            userRequestIds -= i
            lastProcessedId = i
        }
    }

    private fun draw(response: dynamic) {
        val answered = response.requestId as? Number
        if (answered != null) dropAnswered(answered.toInt())

        val uri = response.uri
        val back = historyRequestId
        val step = steps.get(response) as? String
        // while a Back or Forward waits for its answer, the browser is at the entry the user went to: an address from
        // before that answer (the one the answer to a handshake brings) changes nothing
        if (uri != null && uri != undefined && (back == null || (answered != null && answered.toInt() >= back))) {
            bridge.path = uri as String
            // the page's first address, and the answer to a Back, take the place of the browser's entry; so does every
            // address of a step after the one that made its entry (an action's progress, and then its answer): one
            // entry per step of the user's; and so does an address the application said replaces the entry, and the
            // entries before it under the places it names, which goes back to the entry before them when it is that
            // address (a dialog opened from a record and closed); and so does the host's address after a Back or
            // Forward made while the page was not connected, which the host never saw: the two agree again
            val marked = response.uriReplace == true && back == null
            val asked = if (marked) BrowserHistory.placesUnder(response.uriReplaceUnder) else null
            val replace = asked != null || back != null || bridge.firstAddressDue || bridge.addressMovedWhileDown ||
                (step != null && stepAddressShown)
            if (BrowserHistory.showAddress(uri, replace, asked) && step != null) stepAddressShown = true
            bridge.firstAddressDue = false
            bridge.addressMovedWhileDown = false
            historyRequestId = null
        }
        if (step == "ends") stepAddressShown = false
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
        if (isReady()) {
            pendingKeepAlive = window.setTimeout({
                pendingKeepAlive = 0
                if (isReady()) bridge.keepAlive()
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
     * The page stopped: nothing more goes out, no keep-alive, no request of the user's on its way, and the activity
     * indicator down, its timers too, so that none raises it over the stop's alert.
     */
    internal fun halt() {
        handshaking = false
        stopKeepAliveChecks()
        cancelPendingKeepAlive()
        userRequestIds.clear()
        stopSubmitting()
    }

    private fun startSubmitting() {
        if (submittingTimer == 0) {
            submittingTimer = window.setTimeout({
                submittingTimer = 0
                applySubmitting(true)
            }, 200)
        }
        if (submittingTimeout == 0) {
            submittingTimeout = window.setTimeout({
                submittingTimeout = 0
                stopSubmitting()
            }, 15_000)
        }
    }

    private fun stopSubmitting() {
        window.clearTimeout(submittingTimer)
        submittingTimer = 0
        window.clearTimeout(submittingTimeout)
        submittingTimeout = 0
        applySubmitting(false)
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
        console.warn("Remote bridge: a message that is no JSON was discarded", e)
        return null
    }
    return if (value == null || jsTypeOf(value) != "object" || js("Array").isArray(value) as Boolean) null else value
}
