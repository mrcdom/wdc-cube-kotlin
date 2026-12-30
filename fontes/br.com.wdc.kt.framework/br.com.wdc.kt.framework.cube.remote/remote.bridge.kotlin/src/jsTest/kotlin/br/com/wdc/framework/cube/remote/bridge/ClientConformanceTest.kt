package br.com.wdc.framework.cube.remote.bridge

import br.com.wdc.framework.commons.locale.ClientLocale
import kotlinx.browser.window
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.await
import kotlinx.coroutines.delay
import kotlinx.coroutines.promise
import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Int8Array
import kotlin.io.encoding.Base64
import kotlin.js.Promise
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Runs every client fixture of `conformance/client/` against this client, with a fake WebSocket: the runner plays
 * the host, the bridge is the client under test.
 */
class ClientConformanceTest {

    @BeforeTest
    fun installFakeSocket() {
        js(
            """
            globalThis.__sockets = [];
            // the sessions of the clients a fixture let go of: a reconnection one still had due — a session the host
            // could not make waits longer after each attempt — opens a socket a later fixture would take for its own
            globalThis.__retired = globalThis.__retired || [];
            globalThis.__RealWebSocket = globalThis.__RealWebSocket || globalThis.WebSocket;
            function FakeWebSocket(url, protocols) {
                var me = this;
                this.url = url; this.readyState = 0; this.sent = [];
                // a socket's path names its session by the id's route, the part before the dot
                var retired = function (id) { return url.endsWith('/dispatcher/' + id.split('.')[0]); };
                if (globalThis.__retired.some(retired)) return;
                globalThis.__sockets.push(this);
                setTimeout(function () { me.readyState = 1; if (me.onopen) me.onopen({}); }, 0);
            }
            // a file's piece goes as {binary: {header, base64}}: the header parsed, the bytes in Base64 (none when it
            // carries no bytes)
            FakeWebSocket.prototype.send = function (data) {
                if (typeof data !== 'string') {
                    var bytes = new Uint8Array(data);
                    var length = new DataView(data).getUint32(0);
                    var frame = { header: JSON.parse(new TextDecoder().decode(bytes.subarray(4, 4 + length))) };
                    var piece = bytes.subarray(4 + length);
                    if (piece.length > 0) {
                        var text = '';
                        for (var i = 0; i < piece.length; i++) text += String.fromCharCode(piece[i]);
                        frame.base64 = btoa(text);
                    }
                    data = JSON.stringify({ binary: frame });
                }
                this.sent.push(data);
            };
            FakeWebSocket.prototype.close = function () {
                var me = this;
                if (this.readyState === 3) return;
                this.readyState = 3;
                setTimeout(function () { if (me.onclose) me.onclose(new CloseEvent('close', { code: 1000 })); }, 0);
            };
            FakeWebSocket.CONNECTING = 0; FakeWebSocket.OPEN = 1; FakeWebSocket.CLOSING = 2; FakeWebSocket.CLOSED = 3;
            globalThis.WebSocket = FakeWebSocket;
            // the host's /api/session/init: another id at each call, `<route>.<signature>` as the host signs them
            globalThis.__RealFetch = globalThis.__RealFetch || globalThis.fetch;
            globalThis.__sessionIds = globalThis.__sessionIds || 0;
            globalThis.fetch = function (url) {
                if (String(url).endsWith('/api/session/init')) {
                    var n = ++globalThis.__sessionIds;
                    var body = JSON.stringify({ appId: 'route-' + n + '.sig' + n });
                    return Promise.resolve(new Response(body, { status: 200 }));
                }
                return Promise.resolve(new Response('', { status: 404 }));
            };
            """,
        )
    }

    @AfterTest
    fun restoreSocket() {
        js("globalThis.WebSocket = globalThis.__RealWebSocket")
        js("globalThis.fetch = globalThis.__RealFetch")
    }

    @Test
    fun theBridgesOwnKeys_inAnEmptyNamespace_cannotBeChangedByTheHost() {
        js("sessionStorage.clear()")
        js("sessionStorage.setItem('app_id', 'the-tab-id')")
        val bridge = RemoteBridge()
        val delta: dynamic = js("({ session: { app_id: '', app_reloaded_for_session: '', cart: '' }, persistent: { app_id: '' } })")
        val entries = bridge.decipherStorage(delta).map { "${it.scope}:${it.key}" }
        assertTrue(entries == listOf("session:cart", "persistent:app_id"), "the entries taken: $entries")
        js("sessionStorage.clear()")
    }

    @OptIn(DelicateCoroutinesApi::class)
    @Test
    fun aTabWithNoSessionId_asksTheHostForItsOwn_twoTabsThatStartAtOnceGetOneEach(): Promise<Unit> = GlobalScope.promise {
        js("sessionStorage.clear()")
        val before = socketCount()
        val first = RemoteBridge()
        js("sessionStorage.clear()") // the other tab's sessionStorage
        val second = RemoteBridge()
        first.start()
        second.start()
        val sockets: dynamic = js("globalThis.__sockets")
        // each socket opened, and its handshake went out
        for (attempt in 0 until 250) {
            val opened = socketCount() >= before + 2
            if (opened && (before until before + 2).all { (sockets[it].sent.length as Int) > 0 }) break
            delay(20)
        }
        first.stop()
        second.stop()

        val ids = "${first.id}, ${second.id}"
        assertTrue(first.id.contains('.') && second.id.contains('.') && first.id != second.id, "the tabs' ids: $ids")
        val urls = (before until socketCount()).map { sockets[it].url as String }
        // the path names the session by its route only; the whole id goes in the handshake
        val each = urls.size == 2 &&
            urls[0].endsWith("/dispatcher/${first.id.substringBefore('.')}") &&
            urls[1].endsWith("/dispatcher/${second.id.substringBefore('.')}")
        assertTrue(each, "the sockets: $urls")
        val hellos = (before until before + 2).map {
            JSON.parse<dynamic>(sockets[it].sent[0] as String).appId as String?
        }
        assertTrue(hellos == listOf(first.id, second.id), "the handshakes' appId: $hellos, the ids: $ids")
    }

    @OptIn(DelicateCoroutinesApi::class)
    @Test
    fun clientFixtures(): Promise<Unit> = GlobalScope.promise {
        if (CLIENT_FIXTURES.isEmpty()) fail("no client fixtures")
        val failures = ArrayList<String>()
        for ((name, encoded) in CLIENT_FIXTURES) {
            try {
                runFixture(JSON.parse<dynamic>(Base64.decode(encoded).decodeToString()))
            } catch (e: Throwable) {
                failures += "$name: ${e.message}"
            }
        }
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
    }

    /**
     * A browser does not say which of its entries it is at: the page counts them itself, one more for each new entry
     * (`pushState`, or an address set), one less for each Back, as many as a step back over several entries goes.
     * Installed once.
     */
    private fun countHistoryMoves() {
        js(
            "(function () { if (window.__historyIndex !== undefined) return; window.__historyIndex = 0;" +
                " var h = window.history; var push = h.pushState.bind(h); var back = h.back.bind(h);" +
                " var go = h.go.bind(h);" +
                " h.pushState = function (s, u, url) { window.__historyIndex++; return push(s, u, url) };" +
                " h.back = function () { window.__historyIndex--; return back() };" +
                " h.go = function (d) { window.__historyIndex += d; return go(d) } })()",
        )
    }

    private fun historyIndex(): Int = (js("window.__historyIndex") as Number).toInt()

    private suspend fun runFixture(fixture: dynamic) {
        val matcher = FixtureMatcher()
        var bridge: RemoteBridge? = null
        var seen = 0
        var reloaded = false

        // the browser's entries when the fixture's page started, and the one it was at
        var historyBase = 0
        var historyIndexBase = 0
        // the browser's language and time zone, as the fixture gives them
        var localeNow = ClientLocale.UNKNOWN
        countHistoryMoves()
        // a new tab, with Web Crypto even if the last fixture failed without it
        js("sessionStorage.clear()")
        js("localStorage.clear()")
        js("delete globalThis.crypto.subtle")
        val steps = fixture.steps.unsafeCast<Array<dynamic>>()
        for ((index, step) in steps.withIndex()) {
            try {
                when {
                    step.start != undefined -> {
                        window.location.hash = step.start.hash as String
                        js("sessionStorage.removeItem('app_id')")
                        val before = socketCount()
                        bridge?.let(::letGo)
                        if (step.start.noWebCrypto == true) {
                            // as on a page served on plain HTTP; the fixture's end gives it back
                            js("Object.defineProperty(globalThis.crypto, 'subtle', { value: undefined, configurable: true })")
                        }
                        reloaded = false
                        // a page whose browser cannot make the key pair (`keyPairFails`), whatever its cryptography
                        val crypto = defaultChannelCrypto()
                        val channelCrypto = if (step.start.keyPairFails != true) crypto else object : ChannelCrypto by crypto {
                            override suspend fun newKeyAgreement(): KeyAgreement = throw IllegalStateException("no key pair")
                        }
                        // the browser's language and time zone: none, unless the fixture gives them
                        val told = step.start.locale
                        localeNow = if (told == undefined) ClientLocale.UNKNOWN else ClientLocale(told.language as String?, told.timeZone as String?)
                        bridge = RemoteBridge("", channelCrypto).also {
                            it.reloadPage = { reloaded = true }
                            it.locale = { localeNow }
                            // what the page kept before it started
                            val kept = step.start.kept
                            if (kept != undefined) {
                                for (scope in js("Object.keys")(kept).unsafeCast<Array<String>>()) {
                                    val store = it.storeOf(scope) ?: fail("no storage scope $scope")
                                    val entries = kept[scope]
                                    for (key in js("Object.keys")(entries).unsafeCast<Array<String>>()) {
                                        store.set(key, entries[key] as String)
                                    }
                                }
                            }
                            it.start()
                        }
                        // the bridge opens its socket from a coroutine: wait for it
                        repeat(250) { if (socketCount() == before) delay(20) }
                        if (socketCount() == before) fail("the client opened no socket")
                        seen = 0
                        historyBase = window.history.length
                        historyIndexBase = historyIndex()
                    }
                    step.expectSent != undefined -> {
                        val message = storagePlain(bridge!!, nextSent(seen) { seen = it })
                        matcher.match(step.expectSent, message)
                    }
                    step.expectNothingSent != undefined -> {
                        delay(500)
                        while (seen < sentCount()) {
                            val message = withoutKeepAlives(JSON.parse<dynamic>(sentAt(seen)))
                            seen++
                            if (message != null) fail("expected nothing sent, got ${JSON.stringify(message)}")
                        }
                    }
                    step.receive != undefined -> {
                        val message = storageCiphered(bridge!!, withServerKey(matcher.substitute(step.receive)))
                        deliver(JSON.stringify(message))
                        delay(50)
                    }
                    step.expectKept != undefined -> {
                        delay(50)
                        val expected = step.expectKept
                        for (scope in js("Object.keys")(expected).unsafeCast<Array<String>>()) {
                            val store = bridge!!.storeOf(scope) ?: fail("no storage scope $scope")
                            val actual: dynamic = js("({})")
                            for ((key, value) in store.all()) actual[key] = value
                            matcher.match(expected[scope], actual)
                        }
                    }
                    step.setField != undefined -> bridge!!.setFormField(
                        vsid = step.setField.vsid as String,
                        fieldName = step.setField.name as String,
                        fieldValue = step.setField.value,
                    )
                    step.chooseFiles != undefined -> {
                        // the user chooses files: the page keeps them and the event's form data tells the host what
                        // they are
                        val files = step.chooseFiles.files.unsafeCast<Array<dynamic>>().map { file ->
                            val name = file.name
                            val type = file.type ?: ""
                            val bytes = Base64.decode(file.base64 as String)
                            js("new File([new Uint8Array(bytes)], name, { type: type })").unsafeCast<org.w3c.files.Blob>()
                        }
                        bridge!!.setFormField(
                            vsid = matcher.substitute(step.chooseFiles.vsid) as String,
                            fieldName = step.chooseFiles.name as String,
                            fieldValue = bridge!!.chooseFiles(files),
                        )
                    }
                    step.fire != undefined -> bridge!!.submit(step.fire.vsid as String, (step.fire.event as Number).toInt())
                    step.expectScope != undefined -> {
                        val vsid = matcher.substitute(step.expectScope.vsid) as String
                        val binding = bridge!!.viewMap[vsid] ?: fail("no view $vsid")
                        matcher.match(step.expectScope.scope, binding.values)
                    }
                    step.mount != undefined -> bridge!!.mounted(matcher.substitute(step.mount) as String)
                    step.unmount != undefined -> {
                        val vsid = matcher.substitute(step.unmount) as String
                        bridge!!.unmounted(bridge!!.viewMap[vsid] ?: fail("no view $vsid to take off the screen"))
                    }
                    step.expectNoView != undefined -> {
                        val vsid = matcher.substitute(step.expectNoView) as String
                        if (bridge!!.viewMap[vsid] != null) fail("the view $vsid is still there")
                    }
                    step.closeSocket != undefined -> {
                        val init: dynamic = js("({})")
                        init.code = step.closeSocket
                        val socket = socket()
                        socket.readyState = 3
                        socket.onclose(js("new CloseEvent('close', init)"))
                        delay(50)
                    }
                    step.socketError != undefined -> socket().onerror(js("new Event('error')"))
                    step.expectReconnect != undefined -> {
                        val before = socketCount()
                        repeat(250) { if (socketCount() == before) delay(20) }
                        if (socketCount() == before) fail("the client did not connect again")
                        seen = 0
                    }
                    step.expectNoReconnect != undefined -> {
                        // longer than the first wait before a reconnection (2 s)
                        val before = socketCount()
                        delay(3000)
                        if (socketCount() != before) fail("the client connected again")
                    }
                    step.expectAddress != undefined -> {
                        val hash = "#${step.expectAddress.hash}"
                        if (window.location.hash != hash) fail("expected address $hash, was ${window.location.hash}")
                        val entries = window.history.length - historyBase
                        if (entries != (step.expectAddress.entries as Number).toInt()) {
                            fail("expected ${step.expectAddress.entries} entries added, were $entries")
                        }
                        val at = step.expectAddress.at
                        if (at != undefined && historyIndex() - historyIndexBase != (at as Number).toInt()) {
                            fail("expected the entry ${step.expectAddress.at}, was ${historyIndex() - historyIndexBase}")
                        }
                    }
                    step.setLocale != undefined -> {
                        localeNow = ClientLocale(step.setLocale.language as String?, step.setLocale.timeZone as String?)
                    }
                    step.back != undefined -> {
                        val from = window.location.hash
                        window.history.back()
                        repeat(100) { if (window.location.hash == from) delay(20) }
                        if (window.location.hash == from) fail("the browser did not go back")
                    }
                    step.expectReload != undefined -> if (reloaded != (step.expectReload == true)) {
                        fail("expected reload = ${step.expectReload}")
                    }
                    step.expectOutdated != undefined -> if (bridge!!.outdated != (step.expectOutdated == true)) {
                        fail("expected outdated = ${step.expectOutdated}")
                    }
                    else -> fail("unknown step ${JSON.stringify(step)}")
                }
            } catch (e: Throwable) {
                throw AssertionError("step ${index + 1}: ${e.message ?: e.toString()}")
            }
        }
        bridge?.let(::letGo)
        js("delete globalThis.crypto.subtle")
    }

    /** Lets go of a client the fixture is done with: no socket it opens from now on counts. */
    private fun letGo(bridge: RemoteBridge) {
        bridge.stop()
        val id = bridge.id
        // a client let go of before it had an id opens no socket under one
        if (id.isNotEmpty()) js("globalThis.__retired.push(id)")
    }

    // :: The fake socket

    private fun socket(): dynamic = js("globalThis.__sockets[globalThis.__sockets.length - 1]")

    private fun socketCount(): Int = js("globalThis.__sockets.length") as Int

    private fun sentCount(): Int = (socket()?.sent?.length as? Int) ?: 0

    private fun sentAt(i: Int): String = socket().sent[i] as String

    private fun deliver(text: String) {
        val init: dynamic = js("({})")
        init.data = text
        val event: dynamic = js("new MessageEvent('message', init)")
        socket().onmessage(event)
    }

    /** The next message sent that is not only a keep-alive, waiting up to 5 s for it. */
    private suspend fun nextSent(from: Int, advance: (Int) -> Unit): dynamic {
        var i = from
        repeat(250) {
            while (i < sentCount()) {
                val message = withoutKeepAlives(JSON.parse<dynamic>(sentAt(i)))
                i++
                advance(i)
                if (message != null) return message
            }
            delay(20)
        }
        fail("nothing was sent")
    }

    /** The message without the browser's keep-alive events; `null` if nothing but its request id is left. */
    private fun withoutKeepAlives(message: dynamic): dynamic {
        val events = message.event
        if (events != undefined) {
            val kept = events.unsafeCast<Array<String>>().filter { it != "${RemoteBridge.BROWSER_VSID}:2" }
            if (kept.isEmpty()) js("delete message.event") else message.event = kept.toTypedArray()
        }
        val keys = js("Object.keys")(message).unsafeCast<Array<String>>()
        return if (keys.all { it == "requestId" }) null else message
    }

    /** [message] with its `storage` deciphered with the connection's key: a fixture names the values in clear. */
    private suspend fun storagePlain(bridge: RemoteBridge, message: dynamic): dynamic {
        val storage = message.storage
        if (storage != undefined && storage != null) {
            for (scope in js("Object.keys")(storage).unsafeCast<Array<String>>()) {
                val entries = storage[scope]
                for (key in js("Object.keys")(entries).unsafeCast<Array<String>>()) {
                    entries[key] = bridge.dataSecurity.b64Decipher(entries[key] as String)
                }
            }
        }
        return message
    }

    /** [message] with its `storage` ciphered with the connection's key, as a host sends it; `null` stays a removal. */
    private suspend fun storageCiphered(bridge: RemoteBridge, message: dynamic): dynamic {
        val storage = message.storage
        if (storage != undefined && storage != null) {
            for (scope in js("Object.keys")(storage).unsafeCast<Array<String>>()) {
                val entries = storage[scope]
                for (key in js("Object.keys")(entries).unsafeCast<Array<String>>()) {
                    val value = entries[key]
                    if (value != null) entries[key] = bridge.dataSecurity.b64Cipher(value as String)
                }
            }
        }
        return message
    }

    /** The host's Web Crypto: a fixture may take it from the page (`noWebCrypto`), never from the host it plays. */
    private val hostSubtle: dynamic = js("globalThis.crypto.subtle")

    /** `"$serverKey"`: a new P-256 public key, as a host makes one to answer the handshake. */
    private suspend fun withServerKey(message: dynamic): dynamic {
        if (message.serverKey == "\$serverKey") {
            val subtle = hostSubtle
            val pair: dynamic = subtle.generateKey(js("({ name: 'ECDH', namedCurve: 'P-256' })"), true, arrayOf("deriveBits"))
                .unsafeCast<Promise<dynamic>>().await()
            val spki = subtle.exportKey("spki", pair.publicKey).unsafeCast<Promise<ArrayBuffer>>().await()
            message.serverKey = Base64.encode(Int8Array(spki).unsafeCast<ByteArray>())
        }
        return message
    }
}
