package br.com.wdc.framework.cube.remote.bridge

import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.commons.storage.BrowserClientStorage
import br.com.wdc.framework.commons.storage.ClientStorage
import kotlinx.browser.document
import kotlinx.browser.sessionStorage
import kotlinx.browser.window
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.async
import kotlinx.coroutines.await
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.w3c.dom.HTMLAnchorElement
import org.w3c.fetch.RequestInit
import org.w3c.files.Blob
import kotlin.coroutines.cancellation.CancellationException

/**
 * The client side of one remote application (`framework-cube-remote-backend`), in the browser: the session id, the security
 * handshake, the WebSocket exchange, the history, and the scopes of the views the host publishes. One per page.
 *
 * The session id is the tab's, kept in its `sessionStorage` so that a reload keeps the session; a tab with none asks the
 * host for its own (`/api/session/init`, signed by the host) before it connects. Each connection agrees on the session's
 * key ([DataSecurity]); [start] connects and asks for the address in the page's hash; from then on
 * the host sends the scopes, which the views read ([scopeOf], [ViewBinding]), and the views send what the user typed
 * ([setFormField]) and the events ([submit]).
 *
 * What the page keeps for the application ([sessionStore], [persistentStore]) goes to the host, ciphered, in the first
 * message after each handshake, and the host changes it in its answers (`storage`).
 *
 * It uses no UI technology: the React bindings are the module `framework-cube-remote-bridge-react`.
 *
 * @param storageNamespace the prefix of the keys this page keeps in the browser's storage, apart from another page's on
 *   the same origin (as `"store.react-kt:"`)
 */
class RemoteBridge internal constructor(private val storageNamespace: String, channelCrypto: ChannelCrypto) {

    constructor(storageNamespace: String = "") : this(storageNamespace, defaultChannelCrypto())

    companion object {
        /** The browser tab's view: the client's top one. */
        const val BROWSER_VID = "7b32e816a191"
        const val BROWSER_VSID = "$BROWSER_VID:0"

        /** The version of the remote protocol this client speaks: it goes in the handshake (`protocol`). */
        const val PROTOCOL_VERSION = 3

        /** What the user is told when the host does not speak this client's version. */
        const val OUTDATED_MESSAGE = "This page is out of date. Reload it to continue."

        /** What the user is told when another connection took this page's session over (another tab with the same id). */
        const val TAKEN_OVER_MESSAGE = "This page was opened in another tab or window. Reload it to continue here."

        /** What the user is told when the page cannot make the key of its connection. */
        const val INSECURE_MESSAGE = "This page needs a secure connection (HTTPS) to work."

        /** The tab's session id, kept in `sessionStorage` outside any namespace. */
        private const val SESSION_ID_KEY = "app_id"

        /** Set in the tab before reloading for a refused session (4001); cleared once the host accepts one. */
        private const val RELOADED_KEY = "app_reloaded_for_session"

        /** The bridge's own keys: in an empty namespace, the host neither receives them nor may change them. */
        internal val BRIDGE_KEYS = setOf(SESSION_ID_KEY, RELOADED_KEY)

        /** How long a tab waits, at most, before asking the host for a session id again. */
        private const val SESSION_ID_RETRY_MAX_MS = 30_000

        /** How long a tab waits for the host's answer to one request for a session id. */
        private const val SESSION_ID_TIMEOUT_MS = 10_000

        /** The scopes of the protocol's `storage`. */
        internal const val SESSION = "session"
        internal const val PERSISTENT = "persistent"
        internal const val PERSISTENT_SECURE = "persistent-secure"
    }

    /**
     * Whether this page stopped: the host refused this client's protocol version (the page is out of date), or another
     * connection took the session over. Nothing more is sent; the
     * browser's alert says why, and its OK reloads the page.
     */
    var outdated = false
        private set

    /** The session id: the tab's, kept in its `sessionStorage`; empty until the host gives a tab with none its own. */
    var id: String
        private set

    /** Known once the tab has its session id ([newSessionId]). */
    private val idReady: Deferred<Unit>

    /** Counts the starts and stops: a start that waited for the id goes on only if nothing came after it. */
    private var starts = 0

    /** The bindings of the views the host published, by instance id. */
    internal val viewMap = HashMap<String, ViewBinding>()

    /** The session's cipher: a secret form field ([setFormField]) is ciphered with it as its request goes out. */
    val dataSecurity = DataSecurity(channelCrypto)

    internal val baseWebSocketUrl: String
    internal var isConnected = false

    /** The address the client shows (the hash), as the host last signed it. */
    var path = ""
        internal set

    /**
     * Whether the next address the host gives is the page's first: it takes the place of the browser's entry (the
     * address the page was opened at) instead of adding one.
     */
    internal var firstAddressDue = true

    /**
     * Whether the browser's address changed while the page was not connected (a Back or Forward): the host was told
     * nothing, and the next address it gives takes the place of the entry the browser is at, so the two agree again.
     */
    internal var addressMovedWhileDown = false

    internal val collector = ViewGarbageCollector(this)

    /** The files the user chose, until the host reads them. */
    val clientFiles = ClientFiles()
    private val saved = HashSet<String>()
    internal val channel: RequestChannel
    internal val reconnect: ReconnectController

    /** The form data of each view for the next request, by vsid. */
    internal var formMap: dynamic = js("({})")
        private set
    /** Listens to the browser's Back and Forward while the page is started (`popstate`). */
    private var historyListener: ((dynamic) -> Unit)? = null

    /** The tab's storage and the site's, read as the bridge is made (their secure views decipher what they keep). */
    @OptIn(DelicateCoroutinesApi::class)
    private val stores: Deferred<Pair<ClientStorage, ClientStorage>> = GlobalScope.async {
        BridgeKeysGuard(BrowserClientStorage.session(storageNamespace), storageNamespace) to
            BrowserClientStorage.persistent(storageNamespace)
    }

    /** What the page keeps for the application while the tab lives (`sessionStorage`). */
    suspend fun sessionStore(): ClientStorage = stores.await().first

    /** What the page keeps for the application across visits (`localStorage`); its secure view ciphers it at rest. */
    suspend fun persistentStore(): ClientStorage = stores.await().second

    init {
        viewMap[BROWSER_VSID] = ViewBinding(BROWSER_VSID)

        // the tab's session id survives a reload; a tab with none asks the host for its own
        val kept = sessionStorage.getItem(SESSION_ID_KEY)
        id = kept ?: ""
        @OptIn(DelicateCoroutinesApi::class)
        idReady = if (kept != null) CompletableDeferred(Unit) else GlobalScope.async { newSessionId() }

        // the host's routes are at the root, whatever context served the page
        baseWebSocketUrl = (if (window.location.protocol == "http:") "ws://" else "wss://") + window.location.host

        channel = RequestChannel(this)
        reconnect = ReconnectController(this)
    }

    /**
     * Asks the host for a session id (`/api/session/init`), each answer another: two tabs that load at the same instant
     * never share one. A host that does not answer is asked again, waiting longer each time, up to 30 s.
     */
    private suspend fun newSessionId() {
        var wait = 1000
        while (true) {
            try {
                val init: dynamic = js("({ cache: 'no-store' })")
                init.signal = js("AbortSignal").timeout(SESSION_ID_TIMEOUT_MS)
                val answer = window.fetch("/api/session/init", init.unsafeCast<RequestInit>()).await()
                if (!answer.ok) {
                    console.warn("Remote bridge: no session id from the host, HTTP", answer.status)
                } else {
                    val appId = answer.json().await().asDynamic().appId
                    if (jsTypeOf(appId) == "string" && (appId as String).isNotEmpty()) {
                        id = appId
                        sessionStorage.setItem(SESSION_ID_KEY, appId)
                        return
                    }
                    console.warn("Remote bridge: the host answered no session id")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                console.warn("Remote bridge: could not get a session id", e)
            }
            delay(wait.toLong())
            wait = minOf(wait * 2, SESSION_ID_RETRY_MAX_MS)
        }
    }

    // :: Storage

    /**
     * Whether [key] of [scope] is not the application's: the secure view's own (`sec.`) in a plain scope, which would be
     * kept in the clear where the secure values are, or, in an empty namespace, one the bridge keeps for itself.
     */
    private fun reserved(scope: String, key: String): Boolean =
        (scope != PERSISTENT_SECURE && key.startsWith(BrowserClientStorage.SECURE_PREFIX)) ||
            (scope == SESSION && storageNamespace + key in BRIDGE_KEYS)

    /** The page's store of a scope of the protocol's `storage`, or `null` for a scope it does not know. */
    internal suspend fun storeOf(scope: String): ClientStorage? = when (scope) {
        SESSION -> sessionStore()
        PERSISTENT -> persistentStore()
        PERSISTENT_SECURE -> persistentStore().secure()
        else -> null
    }

    /**
     * What the page keeps, for the first message after a handshake: each scope's entries, ciphered with the
     * connection's key; `null` when nothing is kept.
     */
    internal suspend fun storageForTheHost(): dynamic {
        val result: dynamic = js("({})")
        var any = false
        for (scope in arrayOf(SESSION, PERSISTENT, PERSISTENT_SECURE)) {
            val entries = storeOf(scope)!!.all().filterKeys { !reserved(scope, it) }
            if (entries.isEmpty()) continue
            val ciphered: dynamic = js("({})")
            for ((key, value) in entries) ciphered[key] = dataSecurity.b64Cipher(value)
            result[scope] = ciphered
            any = true
        }
        return if (any) result else null
    }

    /**
     * Starts deciphering what the host changed in the page's storage ([delta]), with the key of the connection it came
     * on: each entry with its value being deciphered, or `null` for a removal. Each value starts at once, in the
     * caller's turn, so the key it takes is the current connection's, not one a later handshake installs.
     */
    @OptIn(DelicateCoroutinesApi::class)
    internal fun decipherStorage(delta: dynamic): List<StorageEntry> {
        val entries = ArrayList<StorageEntry>()
        for (scope in arrayOf(SESSION, PERSISTENT, PERSISTENT_SECURE)) {
            val values = delta[scope]
            if (values == null || values == undefined || jsTypeOf(values) != "object") continue
            for (key in js("Object.keys")(values).unsafeCast<Array<String>>()) {
                if (reserved(scope, key)) {
                    val prefix = BrowserClientStorage.SECURE_PREFIX
                    console.warn(
                        if (key.startsWith(prefix)) "Remote bridge: a plain scope's key may not start with $prefix: $key"
                        else "Remote bridge: the host may not write the bridge's own key: $key",
                    )
                    continue
                }
                val ciphered = values[key]
                val value = if (jsTypeOf(ciphered) == "string" && (ciphered as String).isNotEmpty()) {
                    GlobalScope.async(start = CoroutineStart.UNDISPATCHED) { runCatching { dataSecurity.b64Decipher(ciphered) } }
                } else {
                    null
                }
                entries += StorageEntry(scope, key, value)
            }
        }
        return entries
    }

    /** Keeps what [decipherStorage] gave, in order: a removal removes, a value that does not decipher is refused. */
    internal suspend fun keep(entries: List<StorageEntry>) {
        for (entry in entries) {
            val store = storeOf(entry.scope) ?: continue
            val value = entry.value
            if (value == null) {
                store.remove(entry.key)
                continue
            }
            value.await()
                .onSuccess { store.set(entry.key, it) }
                .onFailure { console.warn("Remote bridge: a value the host kept did not decipher", it) }
        }
    }

    // :: Life

    /** Connects (the handshake runs on each connection) and asks the host for the page's address (the browser's event -1). */
    @OptIn(DelicateCoroutinesApi::class)
    fun start() {
        val start = ++starts
        GlobalScope.launch {
            // the socket's address carries the session id; a stop while it was asked for leaves the page unstarted
            idReady.await()
            if (start != starts) return@launch
            ensureConnected()

            // the browser's Back and Forward (pushState and replaceState fire no popstate: no loop)
            historyListener?.let { window.removeEventListener("popstate", it) }
            BrowserHistory.reset()
            val listener: (dynamic) -> Unit = listener@{
                // the bridge's own step back over the entries an address took the place of
                if (BrowserHistory.landed()) return@listener
                val newPath = currentHash()
                when {
                    newPath == path -> {}
                    // not connected: the Back goes nowhere, and the host's address, once it answers, takes the entry
                    channel.down -> addressMovedWhileDown = true
                    else -> onHistoryChange(newPath)
                }
            }
            historyListener = listener
            window.addEventListener("popstate", listener)

            path = currentHash()
            firstAddressDue = true
            addressMovedWhileDown = false
            // the page's own request: it goes also while the page is not connected, with its field
            formDataOf(BROWSER_VSID)["p.path"] = path
            submit(BROWSER_VSID, -1)
        }
    }

    fun stop() {
        starts++
        historyListener?.let { window.removeEventListener("popstate", it) }
        historyListener = null
    }

    /** Connects now, if not connected. */
    fun connect() = reconnect.checkNow()

    /** Opens the socket, if not open; none before the tab has its session id ([start] opens it then). */
    internal fun ensureConnected() {
        if (id.isNotEmpty()) channel.open(reconnect.url)
    }

    internal fun keepAlive() = submit(BROWSER_VSID, 2)

    private fun onHistoryChange(newPath: String) {
        setFormField(BROWSER_VSID, "p.path", newPath)
        submit(BROWSER_VSID, -2)
        channel.historyRequested()
    }

    private fun currentHash(): String = window.location.hash.let { if (it.length > 1) it.substring(1) else "/" }

    // :: Views

    /** The binding of [vsid] (made if missing): the values of its scope, and who repaints when they change. */
    fun bindingOf(vsid: String): ViewBinding =
        viewMap.getOrPut(vsid) { ViewBinding(vsid) }

    /** The scope of [vsid] as it is now (empty if the host has not sent it yet). */
    fun scopeOf(vsid: String): RemoteScope = bindingOf(vsid).scope

    /** The view of [vsid] is on screen / left the screen: a view the host released goes when it leaves the screen. */
    fun mounted(vsid: String) = collector.mount(vsid)

    fun unmounted(binding: ViewBinding) = collector.mark(binding)

    internal fun applyScopes(scopes: Array<dynamic>) {
        for (scope in scopes) {
            val vsid = (if (scope == null) null else scope["#"]) as? String ?: continue
            collector.sent(vsid)
            viewMap.getOrPut(vsid) { ViewBinding(vsid) }.setScope(scope)
        }
    }

    // :: Events

    /**
     * The page went down: the form fields its views set for an event that has not gone are dropped, with the files they
     * name, and none is kept until a handshake is answered ([submit]).
     */
    internal fun dropForm() {
        clientFiles.forgetIn(formMap)
        formMap = js("({})")
    }

    /**
     * Sets what the user typed in a field of [vsid]'s form; it goes with the next event. While the page is not
     * connected, none is kept ([submit]).
     */
    fun setFormField(vsid: String, fieldName: String, fieldValue: Any?) {
        if (channel.down) return
        formDataOf(vsid)[fieldName] = fieldValue
    }

    /**
     * What the user typed in a field of [vsid]'s form (a generated emitter's writer): the value goes in the view's form
     * data and the view's scope holds it, both under the field's name ([name]), so the view shows what was typed and
     * a value the host writes back is a change it sees; `null` takes it out of the scope. While the page is not
     * connected neither is kept ([submit]).
     */
    fun setField(vsid: String, name: String, value: Any?) {
        if (channel.down) return
        formDataOf(vsid)[name] = value
        val binding = viewMap[vsid] ?: return
        if (value == null) binding.remove(name) else binding.set(name, value)
    }

    /**
     * Sets a secret field of [vsid]'s form (a password); it goes with the next event, ciphered with the session's key
     * when its request goes out, with the key of that socket. While the page is not connected, none is kept.
     */
    fun setSecretFormField(vsid: String, fieldName: String, fieldValue: String) {
        if (channel.down) return
        formDataOf(vsid)[fieldName] = SecretValue(fieldValue)
    }

    // :: Files

    /**
     * Keeps the files the user chose (a `File` or a `Blob` each), for the host to read when its presenter asks for
     * them, and tells what an event sends of them (each one's id, name, size and type); a generated sender sends them so.
     * While the page is not connected, none is kept, and the list is empty ([submit]).
     */
    fun chooseFiles(files: List<Blob>): Array<ChosenFile> =
        if (channel.down) emptyArray() else clientFiles.choose(files)

    /** Tells [listener] how each file the host reads goes out; returns what stops telling it. */
    fun onFileProgress(listener: (FileProgress) -> Unit): () -> Unit = clientFiles.onProgress(listener)

    /** The address a download in a scope (`{name, type, url, inline?}`) is fetched at, or `null` for one with none. */
    fun downloadUrl(download: RemoteScope?): String? {
        val url = download?.string("url") ?: return null
        val base = reconnect.url.replaceFirst(Regex("^ws"), "http") + "/"
        return js("new URL(url, base)").href as String
    }

    /**
     * Saves a download, or opens it when it is `inline`, once: a view that draws the same download again saves nothing
     * more (the host takes it out of its field once it is fetched).
     */
    fun saveDownload(download: RemoteScope?) {
        val url = downloadUrl(download) ?: return
        if (!saved.add(url)) return
        val link = document.createElement("a") as HTMLAnchorElement
        link.href = url
        if (download?.boolean("inline") == true) {
            link.target = "_blank"
            link.rel = "noopener"
        } else {
            link.download = download?.string("name") ?: ""
        }
        link.style.display = "none"
        document.body?.appendChild(link)
        link.click()
        link.remove()
    }

    private fun formDataOf(vsid: String): dynamic {
        if (formMap[vsid] == undefined) formMap[vsid] = js("({})")
        return formMap[vsid]
    }

    /**
     * Sends the event [eventId] of [vsid], with the form data set since the last one (the browser's are silent), and
     * says whether it went. Refused while the page is not connected (from a drop until a handshake is answered): no
     * request is made, nothing waits for the connection, and the fields set for it are dropped, so nothing the user did
     * meanwhile runs later; the page shows the connection's state from the browser's scope (`error`). The page's own
     * requests (its start, the keep-alive) are not refused.
     */
    fun submit(vsid: String, eventId: Int): Boolean = send(vsid, eventId, silent = vsid == BROWSER_VSID)

    /** As [submit], without the `submitting` flag. Whether it went. */
    fun submitSilent(vsid: String, eventId: Int): Boolean = send(vsid, eventId, silent = true)

    private fun send(vsid: String, eventId: Int, silent: Boolean): Boolean {
        if (outdated) {
            // the alert's OK: a new page brings a client the host speaks to
            if (vsid == BROWSER_VSID && eventId == 1) reloadPage()
            return false
        }
        val own = vsid == BROWSER_VSID && (eventId == -1 || eventId == 2)
        val form = formMap
        formMap = js("({})")
        if (channel.down && !own) {
            clientFiles.forgetIn(form)
            return false
        }
        channel.submit(form, vsid, eventId, silent)
        return true
    }

    /**
     * What the user is told when the host does not speak this client's version: [OUTDATED_MESSAGE] (English) unless
     * the application gives it in the user's language.
     */
    var outdatedMessage: String = OUTDATED_MESSAGE

    /**
     * What the user is told when another connection took this page's session over (close code 4004: another tab with
     * the same session id): [TAKEN_OVER_MESSAGE] (English) unless the application gives it in the user's language.
     */
    var takenOverMessage: String = TAKEN_OVER_MESSAGE

    /**
     * What the user is told when the page cannot make the key of its connection, so no host would take its handshake:
     * [INSECURE_MESSAGE] (English) unless the application gives it in the user's language.
     */
    var insecureMessage: String = INSECURE_MESSAGE

    /**
     * The language and time zone the page tells the host, read before each message: by default the browser's
     * ([browserLocale]).
     */
    var locale: () -> ClientLocale = ::browserLocale

    /** The host does not speak this client's version: stop, and tell the user through the browser's alert. */
    internal fun markOutdated() = stop(outdatedMessage)

    /** The page cannot make the key of its connection: stop, and tell the user through the browser's alert. */
    internal fun markInsecure() = stop(insecureMessage)

    /** Another connection took the session over: stop, and tell the user through the browser's alert. */
    internal fun markTakenOver() = stop(takenOverMessage)

    /** This page can't go on ([outdated]): nothing more is sent, and the alert's OK reloads it. */
    private fun stop(message: String) {
        // the first reason stays: a page stops once
        if (outdated) return
        outdated = true
        // no keep-alive, no activity indicator, and no reconnection (with its `error`) any more
        channel.halt()
        reconnect.reset()
        clientFiles.clear()
        val browser = viewMap[BROWSER_VSID] ?: return
        val alert: dynamic = js("({ id: -1 })")
        alert.args = arrayOf(message)
        browser.set("alertMessage", alert)
    }

    /** Reloads the page (the conformance runner stands in for it). */
    internal var reloadPage: () -> Unit = { window.location.reload() }

    /**
     * The host does not know this session (close code 4001: its key changed, or the session was made elsewhere). The
     * id kept in the tab is forgotten, so that the new page asks the host for another; if that one is
     * refused too, the page stops and tells the user, instead of reloading forever.
     */
    internal fun sessionInvalid() {
        sessionStorage.removeItem(SESSION_ID_KEY)
        if (sessionStorage.getItem(RELOADED_KEY) != null) {
            sessionStorage.removeItem(RELOADED_KEY)
            markOutdated()
            return
        }
        sessionStorage.setItem(RELOADED_KEY, "1")
        reloadPage()
    }

    /** The host accepted this page's session: a later refusal may reload it again. */
    internal fun sessionAccepted() {
        sessionStorage.removeItem(RELOADED_KEY)
    }

}

/** An entry the host changed in the page's storage: its value being deciphered, or `null` for its removal. */
internal class StorageEntry(val scope: String, val key: String, val value: Deferred<Result<String>>?)

/**
 * The session scope, with the bridge's own keys kept to the bridge: hidden from [all], and
 * refused, with a warning, to [set] and [remove] (they matter only in an empty namespace, where the application's keys
 * and the bridge's share the tab's storage).
 */
internal class BridgeKeysGuard(private val store: ClientStorage, private val namespace: String) : ClientStorage {

    private fun isBridgeKey(key: String): Boolean {
        if (namespace + key !in RemoteBridge.BRIDGE_KEYS) return false
        console.warn("Remote bridge: the session scope may not write the bridge's own key: $key")
        return true
    }

    override fun get(key: String): String? = store.get(key)

    override fun set(key: String, value: String?) {
        if (!isBridgeKey(key)) store.set(key, value)
    }

    override fun remove(key: String) {
        if (!isBridgeKey(key)) store.remove(key)
    }

    override fun all(): Map<String, String> = store.all().filterKeys { namespace + it !in RemoteBridge.BRIDGE_KEYS }

    override fun secure(): ClientStorage = store.secure()
}

/** The browser's language (`navigator.language`) and time zone (`Intl.DateTimeFormat().resolvedOptions().timeZone`). */
fun browserLocale(): ClientLocale {
    val language = js("typeof navigator !== 'undefined' ? navigator.language : undefined") as String?
    val timeZone = try {
        js("Intl.DateTimeFormat().resolvedOptions().timeZone") as String?
    } catch (e: Throwable) {
        null
    }
    return ClientLocale(language, timeZone)
}
