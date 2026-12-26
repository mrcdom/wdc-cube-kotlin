package br.com.wdc.store.nativeui.android

import br.com.wdc.framework.commons.locale.ClientLocale
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.ApiSession
import br.com.wdc.framework.api.security.JceCryptoProvider
import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.framework.commons.storage.AndroidKeystoreClientStorage
import br.com.wdc.store.api.client.OkHttpTransport
import br.com.wdc.store.api.client.StoreApiClient
import br.com.wdc.store.nativeui.android.theme.StoreColors
import br.com.wdc.store.nativeui.android.toolkit.AbstractViewAndroid
import br.com.wdc.store.nativeui.android.toolkit.ViewUpdateScheduler
import br.com.wdc.store.nativeui.android.toolkit.ViewUtils
import br.com.wdc.store.nativeui.android.views.RootViewAndroid
import br.com.wdc.store.presentation.presenter.RootKeys
import br.com.wdc.store.nativeui.android.toolkit.AndroidFiles

class MainActivity : AppCompatActivity() {

    /** The root view: releasing it takes every view it holds along. */
    private var root: AbstractViewAndroid<*>? = null

    /**
     * The application of this activity: made in [onCreate], so it lives exactly as long as the activity (a rotation
     * does not destroy it: the manifest takes the orientation and size changes itself).
     */
    private var app: AndroidNativeStoreApplication? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Allow rotation on tablets (manifest locks portrait by default for phones)
        val isTablet = resources.configuration.smallestScreenWidthDp >= 600
        if (isTablet) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }

        // Edge-to-edge: app draws behind status bar
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = StoreColors.Primary

        val baseUrl = BuildConfig.BASE_URL
        lateinit var app: AndroidNativeStoreApplication
        val actions = initializePlatform(baseUrl, { app.session }) { app.clientLocale }
        ViewUtils.baseUrl = baseUrl
        RootViewAndroid.appContext = this
        AndroidFiles.install(this)

        val prefs = getSharedPreferences("wdc_session", MODE_PRIVATE)
        app = AndroidNativeStoreApplication(AndroidKeystoreClientStorage(prefs), actions)
        this.app = app
        ViewUpdateScheduler.initialize { app }
        // the first navigation runs in the presenters' scope: the network is waited for without blocking this thread,
        // and the root view, mounted right away, repaints when it arrives
        app.launchNavigation {
            app.useDeviceLocale(java.util.Locale.getDefault().toLanguageTag())
            RootKeys(app).flip()
        }

        // every other view is asked for by the view that holds its scope
        val root = app.viewOf(app.rootScope).also { this.root = it }
        setContentView(root.rootView)
    }

    override fun onDestroy() {
        root?.release()
        root = null
        // the next activity makes an application of its own: this one is released, and its session ends on the
        // server (the persistent sign-in stays, for the next one to open a session with)
        app?.release()
        app = null
        super.onDestroy()
    }

    private fun initializePlatform(baseUrl: String, session: () -> ApiSession, locale: () -> ClientLocale): ActionRunner {
        JsonInputFactory.installCommon()
        JsonOutputFactory.installCommon()
        ScheduledExecutor.BEAN.set(AndroidScheduledExecutor())

        val transport = OkHttpTransport(baseUrl)
        return StoreApiClient.connect(transport, JceCryptoProvider(), session, locale)
    }
}
