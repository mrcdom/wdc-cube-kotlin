package br.com.wdc.store.android

import br.com.wdc.framework.commons.locale.ClientLocale
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.ApiSession
import br.com.wdc.framework.api.security.JceCryptoProvider
import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.commons.storage.AndroidKeystoreClientStorage
import br.com.wdc.framework.commons.storage.ClientStorage
import br.com.wdc.store.api.client.OkHttpTransport
import br.com.wdc.store.api.client.StoreApiClient
import br.com.wdc.store.presentation.presenter.RootKeys
import br.com.wdc.store.presentation.StoreApplication
import br.com.wdc.store.view.compose.bridge.ViewUpdateScheduler
import br.com.wdc.store.view.compose.theme.StoreTheme
import br.com.wdc.store.view.compose.util.PlatformConfig
import br.com.wdc.store.view.compose.views.*

class MainActivity : ComponentActivity() {

    private lateinit var app: StoreApplication

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val baseUrl = BuildConfig.BASE_URL
        val actions = initializePlatform(baseUrl, { app.session }) { app.clientLocale }

        val prefs = getSharedPreferences("wdc_session", MODE_PRIVATE)
        app = AndroidStoreApplication(AndroidKeystoreClientStorage(prefs), actions)
        ViewUpdateScheduler.initialize { app }
        // the first navigation runs in the presenters' scope: the network is waited for without blocking this thread,
        // and the root view, mounted right away, repaints when it arrives
        app.launchNavigation {
            app.useDeviceLocale(androidx.compose.ui.text.intl.Locale.current.toLanguageTag())
            RootKeys(app).flip()
        }

        setContent {
            StoreTheme {
                Surface(
                    modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
                    color = MaterialTheme.colorScheme.background
                ) {
                    StoreApp(app)
                }
            }
        }
    }

    /**
     * The next activity (after a rotation too: the manifest leaves configuration changes to Android) makes an
     * application of its own: this one is released, and its session ends on the server (the persistent sign-in
     * stays, for the next one to open a session with).
     */
    override fun onDestroy() {
        if (::app.isInitialized) app.release()
        super.onDestroy()
    }
}

private class AndroidStoreApplication(
    private val persistentStorage: AndroidKeystoreClientStorage,
    override val actions: ActionRunner,
) : StoreApplication() {

    override fun clientPersistentStore(): ClientStorage = persistentStorage
}

private fun initializePlatform(baseUrl: String, session: () -> ApiSession, locale: () -> ClientLocale): ActionRunner {
    PlatformConfig.baseUrl = baseUrl
    JsonInputFactory.installCommon()
    JsonOutputFactory.installCommon()
    ScheduledExecutor.BEAN.set(AndroidScheduledExecutor())

    val transport = OkHttpTransport(baseUrl)
    return StoreApiClient.connect(transport, JceCryptoProvider(), session, locale)
}
