package br.com.wdc.store.view.compose.web

import br.com.wdc.framework.commons.locale.ClientLocale
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.ComposeViewport
import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.ApiSession
import br.com.wdc.framework.api.security.CryptoProvider
import br.com.wdc.framework.api.security.PortableCryptoProvider
import br.com.wdc.framework.commons.codec.Base62
import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.concurrent.WasmScheduledExecutor
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.commons.storage.BrowserClientStorage
import br.com.wdc.framework.commons.storage.ClientStorage
import br.com.wdc.framework.cube.CubeIntent
import br.com.wdc.store.api.client.StoreApiClient
import br.com.wdc.store.api.client.WasmHttpTransport
import br.com.wdc.store.presentation.presenter.RootKeys
import br.com.wdc.store.presentation.StoreApplication
import br.com.wdc.store.view.compose.bridge.ViewUpdateScheduler
import br.com.wdc.store.view.compose.theme.StoreTheme
import br.com.wdc.store.view.compose.views.*
import kotlinx.browser.document
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/**
 * Fixed HMAC key used for signing intents when no user is authenticated.
 * After login, the user's secret, which the app reads from the server after the sign-in, is used instead.
 */
private const val ANONYMOUS_SIGN_KEY = "wdc-store-anonymous-intent-key"

/** The app: the key that signs the addresses is its signed-in user's ([StoreApplication.intentSignKey]). */
private lateinit var signingApp: StoreApplication

/** Where the app keeps what it keeps in the browser: apart from what other pages of the site keep. */
private const val STORAGE_NAMESPACE = "store.compose-web:"

private class ComposeStoreApplication(
    override val actions: ActionRunner,
    private val sessionStore: ClientStorage,
    private val persistentStore: ClientStorage,
) : StoreApplication() {
    override val signsItsAddresses get() = true


    /**
     * The address of a step back the app asked the browser for and the browser has not made yet (`history.back()`
     * goes later): until it lands, the address is that one, though the location still shows the entry being left.
     */
    var steppingBackTo: String? = null

    override fun updateHistory() {
        // asked for once per publication, whether the address changed or not, and before the address is read: a
        // read that fails does not leave the mark to a later address
        val replace = takeHistoryReplace()
        val intent = CubeIntent()
        intent.place = getLastPlace() ?: rootPlace
        publishParameters(intent)

        val intentStr = intent.toString()
        val signature = signIntent(intentStr)
        intent.setParameter("sign", signature)

        val newFragment = intent.toString()
        fragment = newFragment
        if (newFragment == (steppingBackTo ?: getLocationHash())) return
        steppingBackTo = if (jsShowAddress(newFragment.toJsString(), replace)) newFragment else null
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
            // Invalid signature: navigate to current state or root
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
    ScheduledExecutor.BEAN.set(WasmScheduledExecutor())

    // Initialize REST repositories
    val transport = WasmHttpTransport(baseUrl)
    return StoreApiClient.connect(transport, PortableCryptoProvider(), session, locale)
}

@OptIn(ExperimentalComposeUiApi::class)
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
    val baseUrl = getBaseUrl()
    lateinit var app: ComposeStoreApplication
    val actions = initializePlatform(baseUrl, { app.session }) { app.clientLocale }

    app = ComposeStoreApplication(actions, session, persistent)
    signingApp = app
    ViewUpdateScheduler.initialize { app }

    // The session first (the persistent token of the last sign-in): the address may be signed with the user's key.
    // Then the initial path from the URL hash, its signature verified; the root without one.
    app.launchNavigation {
        app.useDeviceLocale(androidx.compose.ui.text.intl.Locale.current.toLanguageTag())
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
    jsOnHashChange {
        app.launchNavigation {
            val newHash = getLocationHash()
            if (newHash == app.steppingBackTo) app.steppingBackTo = null
            if (newHash != app.fragment) {
                if (newHash.isNotBlank()) {
                    app.safeGo(newHash)
                } else {
                    RootKeys(app).flip()
                }
            }
        }
    }

    val target = document.getElementById("ComposeTarget") ?: return

    ComposeViewport(target) {
        StoreTheme {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background
            ) {
                StoreApp(app)
            }
        }
    }
}

@JsFun("() => window.location.origin")
private external fun jsLocationOrigin(): JsString

private fun getBaseUrl(): String {
    return jsLocationOrigin().toString()
}

@JsFun("() => { const h = window.location.hash; return h.startsWith('#') ? h.substring(1) : h; }")
private external fun jsGetLocationHash(): JsString

private fun getLocationHash(): String {
    return jsGetLocationHash().toString()
}

/**
 * Shows the fragment as the page's address: a new entry, which keeps the address of the entry before it (`before`),
 * or, when the application asked (`replace`), the current entry's place — or a step back, when the address is the
 * entry before (a dialog closed back to its screen). Neither `pushState` nor `replaceState` tells `hashchange`; the
 * step back does, later, and its `hashchange` finds the address the app wrote, and does nothing. Whether it stepped
 * back.
 */
@JsFun(
    """(fragment, replace) => {
        const hash = '#' + fragment;
        const state = history.state;
        if (!replace) history.pushState({ before: location.hash }, '', hash);
        else if (state && state.before === hash) { history.back(); return true; }
        else history.replaceState(state, '', hash);
        return false;
    }""",
)
private external fun jsShowAddress(fragment: JsString, replace: Boolean): Boolean

@JsFun("(callback) => { window.addEventListener('hashchange', () => callback()); }")
private external fun jsOnHashChange(callback: () -> Unit)

// --- Local HMAC intent signing ---

/**
 * Returns the HMAC signing key: the user's secret if authenticated,
 * or the fixed anonymous key otherwise.
 */
private fun getSigningKey(): String {
    return signingApp.intentSignKey ?: ANONYMOUS_SIGN_KEY
}

/**
 * Signs an intent string using HMAC-SHA256 with the current signing key.
 * Returns the signature encoded as Base62 (URL-safe).
 */
private fun signIntent(intentStr: String): String {
    val crypto = CryptoProvider.BEAN.get()
    val key = getSigningKey()
    val hash = crypto.hmacSha256(key.encodeToByteArray(), intentStr.encodeToByteArray())
    return Base62.encodeToString(hash)
}

/**
 * Verifies that the given signature matches the expected HMAC for [intentStr].
 * Tries both the current signing key and the anonymous key (in case the user
 * just logged in and the URL was signed with the anonymous key, or vice versa).
 */
private fun verifyIntent(intentStr: String, signature: String): Boolean {
    if (signature.isBlank()) return false
    val crypto = CryptoProvider.BEAN.get()

    // Try current key (the user's or the anonymous one)
    val currentKey = getSigningKey()
    val currentHash = crypto.hmacSha256(currentKey.encodeToByteArray(), intentStr.encodeToByteArray())
    if (Base62.encodeToString(currentHash) == signature) return true

    // Try anonymous key as fallback (transition from anonymous to authenticated)
    if (currentKey != ANONYMOUS_SIGN_KEY) {
        val anonHash = crypto.hmacSha256(ANONYMOUS_SIGN_KEY.encodeToByteArray(), intentStr.encodeToByteArray())
        if (Base62.encodeToString(anonHash) == signature) return true
    }

    return false
}
