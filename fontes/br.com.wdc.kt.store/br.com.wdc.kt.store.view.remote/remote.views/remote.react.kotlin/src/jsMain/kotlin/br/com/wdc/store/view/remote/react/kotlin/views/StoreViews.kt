package br.com.wdc.store.view.remote.react.kotlin.views

import br.com.wdc.framework.cube.remote.bridge.RemoteBridge
import br.com.wdc.framework.cube.remote.bridge.react.RemoteViews
import br.com.wdc.framework.cube.remote.bridge.react.RemoteViewsContext
import br.com.wdc.store.view.remote.react.kotlin.contract.br.com.wdc.framework.cube.AlertEmitter
import br.com.wdc.store.view.remote.react.kotlin.contract.br.com.wdc.framework.cube.ConfirmEmitter
import br.com.wdc.store.view.remote.react.kotlin.contract.presenter.RootEmitter
import br.com.wdc.store.view.remote.react.kotlin.contract.presenter.open.login.LoginEmitter
import br.com.wdc.store.view.remote.react.kotlin.contract.presenter.restricted.cart.CartEmitter
import br.com.wdc.store.view.remote.react.kotlin.contract.presenter.restricted.cart.CartItemEmitter
import br.com.wdc.store.view.remote.react.kotlin.contract.presenter.restricted.home.HomeEmitter
import br.com.wdc.store.view.remote.react.kotlin.contract.presenter.restricted.home.ProductsPanelEmitter
import br.com.wdc.store.view.remote.react.kotlin.contract.presenter.restricted.home.PurchasesPanelEmitter
import br.com.wdc.store.view.remote.react.kotlin.contract.presenter.restricted.products.ProductEmitter
import br.com.wdc.store.view.remote.react.kotlin.contract.presenter.restricted.receipt.ReceiptEmitter
import br.com.wdc.store.view.remote.react.kotlin.views.home.HomeView
import br.com.wdc.store.view.remote.react.kotlin.views.home.ProductsPanelView
import br.com.wdc.store.view.remote.react.kotlin.views.home.PurchasesPanelView
import react.useRequired

/**
 * Registers the component of each Store scope, by the id of its class (the server's `XxxScope.CLASS_ID`, as the
 * generated contract gives it), the framework's dialogs and the browser's included.
 */
fun RemoteViews.registerStoreViews(): RemoteViews = this
    .register(RemoteBridge.BROWSER_VID, BrowserView)
    .register(RootEmitter.CLASS_ID, RootView)
    .register(LoginEmitter.CLASS_ID, LoginView)
    .register(HomeEmitter.CLASS_ID, HomeView)
    .register(ProductsPanelEmitter.CLASS_ID, ProductsPanelView)
    .register(PurchasesPanelEmitter.CLASS_ID, PurchasesPanelView)
    .register(ProductEmitter.CLASS_ID, ProductView)
    .register(CartEmitter.CLASS_ID, CartView)
    .register(CartItemEmitter.CLASS_ID, CartItemView)
    .register(ReceiptEmitter.CLASS_ID, ReceiptView)
    .register(ConfirmEmitter.CLASS_ID, ConfirmView)
    .register(AlertEmitter.CLASS_ID, AlertView)

/** The bridge of the views of the context. */
fun useBridge(): RemoteBridge = useRequired(RemoteViewsContext).bridge
