package br.com.wdc.store.nativeui.web

import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.ApiSession
import br.com.wdc.framework.api.security.CryptoProvider
import br.com.wdc.framework.api.security.PortableCryptoProvider
import br.com.wdc.framework.commons.codec.Base62
import br.com.wdc.framework.commons.concurrent.JsScheduledExecutor
import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.commons.storage.BrowserClientStorage
import br.com.wdc.framework.commons.storage.ClientStorage
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.framework.cube.HistoryReplace
import br.com.wdc.store.api.client.JsHttpTransport
import br.com.wdc.store.api.client.StoreApiClient
import br.com.wdc.store.nativeui.web.bridge.RenderSlot
import br.com.wdc.store.nativeui.web.bridge.ScopeComponentsContext
import br.com.wdc.store.nativeui.web.bridge.ViewUpdateScheduler
import br.com.wdc.store.nativeui.web.theme.StoreTheme
import br.com.wdc.store.nativeui.web.views.*
import br.com.wdc.store.presentation.presenter.RootKeys
import br.com.wdc.store.presentation.StoreApplication
import kotlinx.browser.window
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import mui.material.CssBaseline
import mui.material.styles.ThemeProvider
import react.FC
import react.Props
import react.create
import react.dom.client.createRoot
import web.dom.ElementId
import web.dom.document

/**
 * Fixed HMAC key used for signing intents when no user is authenticated.
 * After login, the user's secret, which the app reads from the server after the sign-in, is used instead.
 */
private const val ANONYMOUS_SIGN_KEY = "wdc-store-anonymous-intent-key"

/** The app: the key that signs the addresses is its signed-in user's ([StoreApplication.intentSignKey]). */
private lateinit var signingApp: StoreApplication

/** Where the app keeps what it keeps in the browser: apart from what other pages of the site keep. */
private const val STORAGE_NAMESPACE = "store.native-web:"

private class JsStoreApplication(
    override val actions: ActionRunner,
    private val sessionStore: ClientStorage,
    private val persistentStore: ClientStorage,
) : StoreApplication() {
    override val signsItsAddresses get() = true


    /**
     * The address the page is to be at once a step back the app asked for lands (`history.go(-(n + 1))` or
     * `history.go(-n)`, which the browser makes later); `null` when none is on its way.
     * While one is, each newer address, marked or not, takes its place here and starts no other step back nor makes
     * an entry: the `popstate` that ends the step back ([landed]) writes it in the entry it lands on.
     */
    private var steppingBackTo: String? = null

    /** Whether a step back the app asked for is on its way. */
    val steppingBack: Boolean get() = steppingBackTo != null

    override fun updateHistory() {
        // asked for once per publication, whether the address changed or not, and before the address is read: a
        // read that fails does not leave the mark to a later address
        val replace = takeHistoryReplacement()
        val intent = CubeIntent()
        intent.place = getLastPlace() ?: rootPlace
        publishParameters(intent)

        val intentStr = intent.toString()
        val signature = signIntent(intentStr)
        intent.setParameter("sign", signature)

        val newFragment = intent.toString()
        fragment = newFragment
        // a step back on its way: the newest address waits for it to land
        if (steppingBackTo != null) {
            steppingBackTo = newFragment
            return
        }
        if (newFragment == getLocationHash()) return
        if (showAddress(newFragment, replace)) steppingBackTo = newFragment
    }

    /**
     * Whether this `popstate` ends a step back the app took: the newest address takes the place of the entry the
     * browser came to, when it is not that entry's already, and the app, which published it, is there already.
     * `popstate` comes with every move through the history, also between two entries of the same address, which
     * brings no `hashchange`; it comes before the `hashchange` of the same move, which then finds the app's address.
     */
    fun landed(): Boolean {
        val address = steppingBackTo ?: return false
        steppingBackTo = null
        if (getLocationHash() != address) window.history.replaceState(window.history.state, "", "#$address")
        return true
    }

    suspend fun safeGo(path: String?) {
        val intent = CubeIntent.parse(path ?: "")
        if (intent.place == null) {
            intent.place = rootPlace
        }

        val actualSignature = (intent.removeParameter("sign") as? String) ?: ""
        val intentStr = intent.toString()

        if (verifyIntent(intentStr, actualSignature)) {
            flip(intent)
        } else {
            updateHistory()
            val newIntent = newIntent()
            if (newIntent.place == null) {
                newIntent.place = rootPlace
            }
            flip(newIntent)
        }
    }

    override fun clientSessionStore(): ClientStorage = sessionStore

    override fun clientPersistentStore(): ClientStorage = persistentStore
}

private fun initializePlatform(baseUrl: String, session: () -> ApiSession, locale: () -> ClientLocale): ActionRunner {
    // Install platform services
    JsonInputFactory.installCommon()
    JsonOutputFactory.installCommon()
    ScheduledExecutor.BEAN.set(JsScheduledExecutor())

    // Initialize REST repositories
    val transport = JsHttpTransport(baseUrl)
    return StoreApiClient.connect(transport, PortableCryptoProvider(), session, locale)
}

/** The stores are read first (the secure view's values are deciphered when it is made), then the app starts. */
fun main() {
    MainScope().launch {
        start(
            session = BrowserClientStorage.session(STORAGE_NAMESPACE),
            persistent = BrowserClientStorage.persistent(STORAGE_NAMESPACE),
        )
    }
}

private fun start(session: ClientStorage, persistent: ClientStorage) {
    // Inject subtle scrollbar CSS: thumb is white (invisible) by default, visible on hover
    document.head?.let { head ->
        val style = document.createElement("style")
        style.textContent = """
            ::-webkit-scrollbar { width: 6px; }
            ::-webkit-scrollbar-track { background: transparent; }
            ::-webkit-scrollbar-thumb { background-color: white; border-radius: 3px; transition: background-color 0.2s; }
            ::-webkit-scrollbar-thumb:hover { background-color: rgba(0,0,0,0.25); }
            ::-webkit-scrollbar-thumb:active { background-color: rgba(0,0,0,0.4); }
            * { scrollbar-width: thin; scrollbar-color: white transparent; }
            *:hover { scrollbar-color: rgba(0,0,0,0.15) transparent; }
        """.trimIndent()
        head.appendChild(style)
    }

    val baseUrl = window.location.origin
    lateinit var app: JsStoreApplication
    val actions = initializePlatform(baseUrl, { app.session }) { app.clientLocale }

    app = JsStoreApplication(actions, session, persistent)
    signingApp = app
    ViewUpdateScheduler.initialize { app }

    // The session first (the persistent token of the last sign-in): the address may be signed with the user's key.
    // Then the initial path from the URL hash, its signature verified; the root without one.
    app.launchNavigation {
        app.useDeviceLocale(window.navigator.language)
        app.resumeSession()
        val hash = getLocationHash()
        if (hash.isNotBlank()) {
            app.safeGo(hash)
        } else {
            RootKeys(app).flip()
        }
    }

    // Listen for browser back/forward and manual URL hash changes
    // As an action of the application: it waits for the one in progress (a purchase waiting on the network) instead
    // of navigating in the middle of it — which then went on and jumped to where it meant to go.
    // the app's own step back ends at its `popstate`, before the `hashchange` of the same move, if any
    window.addEventListener("popstate", { app.landed() })
    window.addEventListener("hashchange", {
        if (app.steppingBack) return@addEventListener
        app.launchNavigation {
            val newHash = getLocationHash()
            if (newHash != app.fragment) {
                if (newHash.isNotBlank()) {
                    app.safeGo(newHash)
                } else {
                    RootKeys(app).flip()
                }
            }
        }
    })

    val container = document.getElementById(ElementId("app")) ?: return

    val rootComponent = FC<Props> {
        ThemeProvider {
            theme = StoreTheme

            CssBaseline()

            ScopeComponentsContext.Provider {
                value = storeViews
                RenderSlot { scope = app.rootScope }
            }
        }
    }

    createRoot(container).render(rootComponent.create())
}

/** How many addresses before it an entry keeps: a replace goes back over no more entries than these. */
private const val TRAIL_LIMIT = 32

/** The addresses of the entries before the one with [state], the first to the last; none for an entry not ours. */
private fun trailOf(state: Any?): List<String> {
    val trail = state?.asDynamic()?.trail
    return if (js("Array").isArray(trail) as Boolean) trail.unsafeCast<Array<String>>().toList() else emptyList()
}

/**
 * Shows [fragment] as the page's address: a new entry, which keeps the addresses of the entries before it (`trail`,
 * the last 32), or, when the application asked ([replace]), the place of the current entry and of the entries just
 * before it whose place (the text before the `?`) is under the place it named ([HistoryReplace.placesUnder]) — or a
 * step back, to the entry before them when it is the address (`history.go(-(n + 1))`: a dialog closed back to its
 * screen), else to the earliest of them (`history.go(-n)`), where its `popstate` writes the address. Neither
 * `pushState` nor `replaceState` tells `popstate` or `hashchange`; a step back does, later. Whether it stepped back.
 */
private fun showAddress(fragment: String, replace: HistoryReplace?): Boolean {
    val hash = "#$fragment"
    val history = window.history
    val state = history.state
    val trail = trailOf(state)
    if (replace == null) {
        val next = js("({})")
        next.trail = (trail + window.location.hash).takeLast(TRAIL_LIMIT).toTypedArray()
        history.pushState(next, "", hash)
        return false
    }
    val under = replace.entriesBefore(trail.map { it.removePrefix("#") })
    if (trail.getOrNull(trail.size - 1 - under) == hash) {
        history.go(-(under + 1))
        return true
    }
    if (under > 0) {
        history.go(-under)
        return true
    }
    history.replaceState(state, "", hash)
    return false
}

private fun getLocationHash(): String {
    val h = window.location.hash
    return if (h.startsWith("#")) h.substring(1) else h
}

// --- Local HMAC intent signing ---

private fun getSigningKey(): String {
    return signingApp.intentSignKey ?: ANONYMOUS_SIGN_KEY
}

private fun signIntent(intentStr: String): String {
    val crypto = CryptoProvider.BEAN.get()
    val key = getSigningKey()
    val hash = crypto.hmacSha256(key.encodeToByteArray(), intentStr.encodeToByteArray())
    return Base62.encodeToString(hash)
}

private fun verifyIntent(intentStr: String, signature: String): Boolean {
    if (signature.isBlank()) return false
    val crypto = CryptoProvider.BEAN.get()

    val currentKey = getSigningKey()
    val currentHash = crypto.hmacSha256(currentKey.encodeToByteArray(), intentStr.encodeToByteArray())
    if (Base62.encodeToString(currentHash) == signature) return true

    if (currentKey != ANONYMOUS_SIGN_KEY) {
        val anonHash = crypto.hmacSha256(ANONYMOUS_SIGN_KEY.encodeToByteArray(), intentStr.encodeToByteArray())
        if (Base62.encodeToString(anonHash) == signature) return true
    }

    return false
}
