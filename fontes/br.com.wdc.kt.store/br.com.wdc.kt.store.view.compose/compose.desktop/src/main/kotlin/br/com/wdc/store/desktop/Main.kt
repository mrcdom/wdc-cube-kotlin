package br.com.wdc.store.desktop

import br.com.wdc.framework.commons.locale.ClientLocale
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.ApiSession
import br.com.wdc.framework.api.security.JceCryptoProvider
import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.commons.storage.ClientStorage
import br.com.wdc.framework.commons.storage.PreferencesClientStorage
import br.com.wdc.store.api.client.OkHttpTransport
import br.com.wdc.store.api.client.StoreApiClient
import br.com.wdc.store.presentation.presenter.RootKeys
import br.com.wdc.store.presentation.StoreApplication
import br.com.wdc.store.view.compose.bridge.ViewUpdateScheduler
import br.com.wdc.store.view.compose.theme.StoreTheme
import br.com.wdc.store.view.compose.util.PlatformConfig
import br.com.wdc.store.view.compose.views.*
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

fun main() {
    // Set macOS app name before any AWT initialization
    System.setProperty("apple.awt.application.name", "WDC Store")

    val baseUrl = System.getProperty("baseUrl", "http://localhost:8080")
    lateinit var app: DesktopStoreApplication
    val actions = initializePlatform(baseUrl, { app.session }) { app.clientLocale }

    // Set macOS Dock icon
    try {
        val iconUrl = Thread.currentThread().contextClassLoader.getResource("icon.png")
        if (iconUrl != null) {
            val image = javax.imageio.ImageIO.read(iconUrl)
            if (java.awt.Taskbar.isTaskbarSupported()) {
                java.awt.Taskbar.getTaskbar().iconImage = image
            }
        }
    } catch (_: Exception) { }

    app = DesktopStoreApplication(actions)
    ViewUpdateScheduler.initialize { app }
    // the first navigation runs in the presenters' scope: the network is waited for without blocking this thread,
    // and the window, shown right away, repaints when it arrives
    app.launchNavigation {
        app.useDeviceLocale(androidx.compose.ui.text.intl.Locale.current.toLanguageTag())
        RootKeys(app).flip()
    }

    // however the process ends (the window closed, Cmd+Q, a signal), the application is released, its session ends on
    // the server (the persistent sign-in stays for the next run), and the process waits a little for that sign-out
    Runtime.getRuntime().addShutdownHook(Thread {
        app.release()
        runBlocking { withTimeoutOrNull(2.seconds) { app.releaseSignOut?.join() } }
    })

    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = "WDC Store",
            icon = painterResource("icon.png"),
            state = rememberWindowState(width = 1024.dp, height = 768.dp)
        ) {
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
}

private class DesktopStoreApplication(override val actions: ActionRunner) : StoreApplication() {

    private val persistentStore = PreferencesClientStorage(DesktopStoreApplication::class.java)

    override fun clientPersistentStore(): ClientStorage = persistentStore
}

private fun initializePlatform(baseUrl: String, session: () -> ApiSession, locale: () -> ClientLocale): ActionRunner {
    PlatformConfig.baseUrl = baseUrl
    JsonInputFactory.installCommon()
    JsonOutputFactory.installCommon()
    ScheduledExecutor.BEAN.set(DesktopScheduledExecutor())

    val transport = OkHttpTransport(baseUrl)
    return StoreApiClient.connect(transport, JceCryptoProvider(), session, locale)
}
