package br.com.wdc.store.view.remote.react.kotlin

import br.com.wdc.framework.cube.remote.bridge.RemoteBridge
import br.com.wdc.framework.cube.remote.bridge.react.RemoteViews
import br.com.wdc.framework.cube.remote.bridge.react.RemoteViewsContext
import br.com.wdc.store.i18n.connectionInsecurePage
import br.com.wdc.store.i18n.connectionOutdatedPage
import br.com.wdc.store.i18n.connectionReplacedPage
import br.com.wdc.store.view.remote.react.kotlin.theme.StoreTheme
import br.com.wdc.store.view.remote.react.kotlin.util.messages
import br.com.wdc.store.view.remote.react.kotlin.views.registerStoreViews
import mui.material.CssBaseline
import mui.material.styles.ThemeProvider
import react.FC
import react.Props
import react.create
import react.dom.client.createRoot
import web.dom.ElementId
import web.dom.document

/**
 * The remote view's client: the presenters run on the server, which sends the scopes over a WebSocket; this page paints
 * them, starting from the browser view, and sends back what the user typed and did.
 */
fun main() {
    // what this page keeps in the browser for the application goes under its own prefix, apart from the other pages
    // of the same origin; the bridge's own alerts (a page older than the host) in the user's language too
    val bridge = RemoteBridge(storageNamespace = "store.react-kt:").apply {
        outdatedMessage = messages.connectionOutdatedPage()
        takenOverMessage = messages.connectionReplacedPage()
        insecureMessage = messages.connectionInsecurePage()
    }
    val views = RemoteViews(bridge).registerStoreViews()

    val container = document.getElementById(ElementId("root")) ?: return
    val root = FC<Props> {
        ThemeProvider {
            theme = StoreTheme
            CssBaseline()
            RemoteViewsContext.Provider(views) {
                views.render(this, RemoteBridge.BROWSER_VSID)
            }
        }
    }
    createRoot(container).render(root.create())

    bridge.start()
}
