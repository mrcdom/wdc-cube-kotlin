# remote.react.kotlin

The **remote view's client written in Kotlin**: React + Material UI through kotlin-wrappers, compiled to JavaScript by
the Kotlin toolchain (Kotlin/JS, webpack through the Gradle plugin).

In the remote view the presenters run on the server (`framework-cube-remote-backend`, on Javalin). The server sends the
scopes over a WebSocket; this client only paints them and sends back what the user typed (form fields) and did
(events). It knows the protocol — vids, field names, event codes — and nothing else: no presenters, no domain, no
persistence.

It is the Kotlin counterpart of the TypeScript client ([`remote.react.typescript`](../remote.react.typescript/)):
same screens, the same text catalog (`:store-i18n`), in en-US or pt-BR, same protocol, so the same server drives either of them.

It builds on the framework modules [`:framework-cube-remote-bridge`](../../../../br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube.remote/remote.bridge.kotlin/) and [`:framework-cube-remote-bridge-react`](../../../../br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube.remote/remote.bridge.kotlin.react/)
(`RemoteBridge`, `RemoteScope`, and the React bindings `RemoteViews`, `useView`, `remoteView`), which do the
session, the security handshake, the WebSocket exchange, the history and the view collection.

## How a view looks

```kotlin
val CartItemView = FC<RemoteViewProps> { props ->
    val (state, send) = useCartItemScope(props)   // repaints when the server sends this view's scope
    val quantity = state.quantity ?: 0

    IconButton {
        onClick = { send.onModifyQuantity(quantity + 1) }   // the row's "modify quantity" event, with p.quantity
    }
}
```

`useCartItemScope`, with the `CartItemState` and the `CartItemEmitter` it returns, is the **view contract**, generated from the scopes
([ADR 0086](../../../../../docs/adr/0086-the-remote-views-contract-is-generated-from-the-scopes.md)): one file per
scope under `contract/` (`XState`, the scope's fields, typed, with the scope's KDoc; `XEmitter`, one function per event,
which sets the event's form values and sends its code, `submitSilent` for an event the scope marks silent, and the
scope's `CLASS_ID`). One file holds the scopes of one source file (`HomeScope.kt` has the Home and its two panels). No Store view writes an event code, a form field name or a scope field name by hand; the browser view (`BrowserView.kt`) is the exception, because its scope is the remote layer's, not the Store's, and the contract holds the Store's scopes. After a scope
changes, `./gradlew :store-scripts:generateViewContract` writes the contract again; `ViewContractTest` fails while the
committed files differ from the scopes.

A nested scope arrives as the id of its view (`"<name>ViewId"`, or `"<name>ViewIds"` for a list), which the state
gives as `contentViewId` or `rowsViewIds`, and is drawn with `remoteView(state.contentViewId)`. Each view is registered in `views/StoreViews.kt` by its emitter's `CLASS_ID`.

A value the user typed that must not travel in the clear — the login's password — is an argument the emitter sets with
`setSecretFormField` (the scope says it is ciphered): the bridge ciphers it when the request goes out.

The browser view shows the server's alert by its code: `-1` a text, `-2` an address that could not be reached. The
Store's unexpected error is not an alert: the root view shows the root's `errorMessage` as a toast over the screen when
`errorSeq` changes, one per error; and the root's `dialogViewId` (a confirmation or an alert of the framework's
`Dialogs`, one at a time) as a modal over the content, in `views/DialogViews.kt`. The texts
the bridge itself shows when it stops — the page is out of date, or was opened in another tab — are given to it in
`Main.kt`, from the catalog (`connection.outdatedPage`, `connection.replacedPage`).

| View | vid | Events (form fields) |
|------|-----|----------------------|
| Browser | `7b32e816a191` | 1 alert OK (the bridge sends -1, -2 and 2 itself) |
| Root | `f2d345c4a610` | — |
| Login | `c677cda52d14` | 1 sign in (`userName`, `password` ciphered with the session's key) |
| Home | `473dbdd7a36a` | 1 sign out (asks first: a confirmation), 2 open the cart |
| Products panel | `a1b2c3d4e5f6` | 1 open a product (`p.productId`) |
| Purchases panel | `b3c4d5e6f7a8` | 1 open a receipt (`p.purchaseId`), 2 page (`p.page`), 3 rows that fit (`p.capacity`, silent) |
| Product | `48b693f67410` | 1 back, 2 add to cart (`p.quantity`), 3 change the price (`p.price`; the editor only when `priceEditable`; asks first: a confirmation) |
| Cart | `7eb485e5f843` | 1 buy, 3 continue shopping |
| Cart row | `c8a1f0e2b7d4` | 1 remove (asks first: a confirmation), 2 change the quantity (`p.quantity`) |
| Receipt | `e8d0bd8ae3bc` | 1 continue shopping |
| Confirm (`ConfirmScope`) | `5d1c8e3a9f27` | 1 yes, 2 no (also Escape or a click outside) |
| Alert (`AlertScope`) | `a84f2b6c03d9` | 1 close (OK, Escape or a click outside) |

## Build, deploy, run

From `fontes/`:

```bash
./gradlew :view-remote-react-kotlin:jsBrowserDistribution   # production bundle in build/dist/js/productionExecutable
```

To publish it to the backend:

```bash
br.com.wdc.kt.store/br.com.wdc.kt.store.view.remote/remote.views/remote.react.kotlin/deploy.sh
```

`deploy.sh` builds the production bundle, copies it to `fontes/work/deployment/remote.react.kotlin/` (not versioned) and
gzips the JavaScript next to it. The backend serves each folder of its working directory's `deployment/` as a context,
so with the backend running (`./gradlew :backend:run`) open <http://localhost:8080/remote.react.kotlin/>. The page must come
from the backend: the session id the bridge asks for (`/api/session/init`), the WebSocket and the product images are at the
backend's root. Deploy again whenever this module or the bridge changes.

## Files

```
remote.react.kotlin/
├── build.gradle.kts          Kotlin/JS executable, kotlin-wrappers (React, MUI) and the npm packages
├── deploy.sh                 builds and publishes to fontes/work/deployment/remote.react.kotlin/
└── src/jsMain/
    ├── resources/
    │   ├── index.html        the page: fonts, scrollbars, #root
    │   ├── context.html      the client's description on the backend's landing page
    │   └── favicon.png
    └── kotlin/br/com/wdc/store/view/remote/react/kotlin/
        ├── Main.kt           creates the bridge (with the texts it shows when it stops, from the catalog), registers
        │                     the views, renders the browser view, starts
        ├── theme/StoreTheme.kt   MUI theme from the design tokens (`StoreTokens`)
        ├── contract/         generated from the scopes (./gradlew :store-scripts:generateViewContract):
        │                     XState, XEmitter and useXScope per scope, and the structures they carry
        ├── util/Format.kt    prices, days (the scope's, in the page's language), product image path, HTML to text
        ├── util/PageMessages.kt  the page's Messages (navigator.language), Message.text() and ScopeError.text()
        └── views/
            ├── StoreViews.kt     the views' registration, by their emitters' CLASS_ID; useBridge()
            ├── BrowserView.kt    progress bar, "Not connected" bar, the server's alert, the content
            ├── RootView.kt
            ├── LoginView.kt
            ├── ProductView.kt
            ├── CartView.kt       the cart and its rows (CartItemView)
            ├── ReceiptView.kt
            ├── DialogViews.kt    the framework's confirmation and alert, over the content (ConfirmView, AlertView)
            └── home/
                ├── HomeView.kt           header, then the content or the two panels (tabs when narrow)
                ├── HeaderPanel.kt
                ├── ProductsPanelView.kt
                └── PurchasesPanelView.kt
```
