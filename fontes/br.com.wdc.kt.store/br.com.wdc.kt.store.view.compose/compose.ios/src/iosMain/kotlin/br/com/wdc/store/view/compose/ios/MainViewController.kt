package br.com.wdc.store.view.compose.ios

import br.com.wdc.framework.commons.locale.ClientLocale
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.ComposeUIViewController
import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.ApiSession
import br.com.wdc.framework.api.security.PortableCryptoProvider
import br.com.wdc.framework.commons.concurrent.IosScheduledExecutor
import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.commons.storage.ClientStorage
import br.com.wdc.framework.commons.storage.IosKeychainClientStorage
import br.com.wdc.store.api.client.IosHttpTransport
import br.com.wdc.store.api.client.StoreApiClient
import br.com.wdc.store.presentation.presenter.RootKeys
import br.com.wdc.store.presentation.StoreApplication
import br.com.wdc.store.view.compose.bridge.ViewUpdateScheduler
import br.com.wdc.store.view.compose.theme.StoreTheme
import br.com.wdc.store.view.compose.util.PlatformConfig
import br.com.wdc.store.view.compose.views.*
import platform.UIKit.UIViewController

private class IosStoreApplication(override val actions: ActionRunner) : StoreApplication() {

    private val persistentStore = IosKeychainClientStorage()

    override fun clientPersistentStore(): ClientStorage = persistentStore
}

private fun initializePlatform(baseUrl: String, session: () -> ApiSession, locale: () -> ClientLocale): ActionRunner {
    // Configure platform base URL for image loading
    PlatformConfig.baseUrl = baseUrl

    // Install platform services
    JsonInputFactory.installCommon()
    JsonOutputFactory.installCommon()
    ScheduledExecutor.BEAN.set(IosScheduledExecutor())

    // Initialize REST repositories
    val transport = IosHttpTransport(baseUrl)
    return StoreApiClient.connect(transport, PortableCryptoProvider(), session, locale)
}

/**
 * Creates the main UIViewController for the Store app.
 * Call from Swift: MainViewControllerKt.MainViewController(baseUrl: "http://...")
 */
fun MainViewController(baseUrl: String): UIViewController {
    lateinit var app: IosStoreApplication
    val actions = initializePlatform(baseUrl, { app.session }) { app.clientLocale }

    app = IosStoreApplication(actions)
    ViewUpdateScheduler.initialize { app }
    // the first navigation runs in the presenters' scope: the network is waited for without blocking this thread,
    // and the window, shown right away, repaints when it arrives
    app.launchNavigation {
        app.useDeviceLocale(androidx.compose.ui.text.intl.Locale.current.toLanguageTag())
        RootKeys(app).flip()
    }

    return ComposeUIViewController {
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
