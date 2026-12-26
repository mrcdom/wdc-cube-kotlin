package br.com.wdc.store.nativeui.ios

import br.com.wdc.framework.commons.locale.ClientLocale
import br.com.wdc.framework.api.ActionRunner
import br.com.wdc.framework.api.ApiSession
import br.com.wdc.framework.api.security.PortableCryptoProvider
import br.com.wdc.framework.commons.concurrent.IosScheduledExecutor
import br.com.wdc.framework.commons.concurrent.ScheduledExecutor
import br.com.wdc.framework.commons.serialization.JsonInputFactory
import br.com.wdc.framework.commons.serialization.JsonOutputFactory
import br.com.wdc.framework.commons.serialization.installCommon
import br.com.wdc.store.api.client.IosHttpTransport
import br.com.wdc.store.api.client.StoreApiClient
import br.com.wdc.store.nativeui.ios.theme.StoreColors
import br.com.wdc.store.nativeui.ios.toolkit.ViewUtils
import br.com.wdc.store.presentation.presenter.RootKeys
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSLocale
import platform.Foundation.preferredLanguages
import platform.UIKit.*

/**
 * Initializes platform services (serialization, HTTP transport, repositories).
 */
private fun initializePlatform(baseUrl: String, session: () -> ApiSession, locale: () -> ClientLocale): ActionRunner {
    JsonInputFactory.installCommon()
    JsonOutputFactory.installCommon()
    ScheduledExecutor.BEAN.set(IosScheduledExecutor())

    val transport = IosHttpTransport(baseUrl)
    return StoreApiClient.connect(transport, PortableCryptoProvider(), session, locale)
}

/**
 * Creates the main UIViewController for the iOS native Store app.
 * Call from Swift: AppBootstrapKt.createRootViewController(baseUrl: "http://...")
 */
@OptIn(ExperimentalForeignApi::class)
fun createRootViewController(baseUrl: String): UIViewController {
    // Initialize platform services
    lateinit var app: IosNativeStoreApplication
    val actions = initializePlatform(baseUrl, { app.session }) { app.clientLocale }

    // Configure view utilities
    ViewUtils.baseUrl = baseUrl

    // Create the application (it holds the view catalog)
    app = IosNativeStoreApplication(actions)

    // Create root ViewController
    val viewController = UIViewController()
    viewController.view.backgroundColor = StoreColors.Background

    // the first navigation runs in the presenters' scope: the network is waited for without blocking the main thread,
    // and the root view, mounted right away, repaints when it arrives
    app.launchNavigation {
        app.useDeviceLocale(NSLocale.preferredLanguages.firstOrNull() as String?)
        RootKeys(app).flip()
    }

    // Mount the root view: every other view is asked for by the view that holds its scope
    run {
        val rv = app.viewOf(app.rootScope).rootView
        rv.translatesAutoresizingMaskIntoConstraints = false
        viewController.view.addSubview(rv)

        NSLayoutConstraint.activateConstraints(listOf(
            rv.topAnchor.constraintEqualToAnchor(viewController.view.safeAreaLayoutGuide.topAnchor),
            rv.leadingAnchor.constraintEqualToAnchor(viewController.view.leadingAnchor),
            rv.trailingAnchor.constraintEqualToAnchor(viewController.view.trailingAnchor),
            rv.bottomAnchor.constraintEqualToAnchor(viewController.view.bottomAnchor)
        ))
    }

    return viewController
}
