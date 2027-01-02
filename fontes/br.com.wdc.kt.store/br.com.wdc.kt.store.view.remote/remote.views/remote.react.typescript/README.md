# WDC Store — React Client

SPA frontend of the WDC Store system, built with **React 19**, **TypeScript** and **MUI 9**. It talks to the backend over a **bidirectional WebSocket**, receiving the presenters' scopes serialized and sending events back.

See the [architecture documentation](../../../../../docs/architecture-react.md) for details of the protocol and the communication cycle.

## Stack

| Technology | Version | Purpose |
|-----------|--------|------------|
| React | 19 | Reactive UI |
| TypeScript | 7.1 (ES2024 target) | Static typing; `tsc` checks the types (`pnpm run typecheck`), Vite compiles |
| MUI (Material UI) | 9 | Visual components |
| Emotion | 11 | CSS-in-JS (MUI engine) |
| Vite | 8.4 | Bundler (`vite.config.mts`) |
| Prettier | 3.10 | Code formatting |
| Oxlint | 1.97 | Linting |

The protocol client (coordinator, WebSocket, security handshake, view bindings) is the framework package [`wdc-cube-kotlin-remote-bridge`](../../../../br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube.remote/remote.bridge.typescript/), and its React bindings (the `bridge` object, the hooks, the view base classes) are [`wdc-cube-kotlin-remote-bridge-react`](../../../../br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube.remote/remote.bridge.typescript.react/); both are imported from source through aliases. This client supplies the views, the theme and the texts.

## Project Structure

```mermaid
graph TD
    src["src/"]
    src --> indexHtml["index.html"]
    src --> scripts["scripts/"]

    scripts --> indexTsx["index.tsx<br/><small>Bootstrap: theme, view registration, render</small>"]
    scripts --> theme["theme.ts<br/><small>MUI theme from the design tokens, breakpoint</small>"]
    scripts --> tokens["tokens.ts<br/><small>Design tokens, generated from :store-design<br/>(./gradlew :store-scripts:generateDesignTokens)</small>"]
    scripts --> messages["messages.ts, messages.pt-BR.ts<br/><small>Text catalogs, generated from :store-i18n<br/>(./gradlew :store-scripts:generateMessages)</small>"]
    scripts --> i18n["i18n.ts<br/><small>The page's Messages, from navigator.language,<br/>and its language's texts loaded before the page draws</small>"]

    scripts --> contract["generated/contract/<br/><small>XState and XEmitter per scope, generated from the scopes<br/>(./gradlew :store-scripts:generateViewContract)</small>"]

    scripts --> utils["utils/ — Utilities"]
    utils --> FormatUtils["DateUtils.ts, NumberUtils.ts"]
    utils --> EndpointUtils["EndpointUtils.ts<br/><small>Product image path</small>"]

    scripts --> views["views/ — Components"]
    views --> BrowserView["BrowserView.tsx<br/><small>Connection, alerts, loading</small>"]
    views --> RootView["RootView.tsx<br/><small>Root container</small>"]
    views --> DialogViews["DialogViews.tsx<br/><small>ConfirmView, AlertView</small>"]
    views --> LoginView["LoginView.tsx"]
    views --> HomeView["HomeView.tsx"]
    views --> ProductView["ProductView.tsx"]
    views --> CartView["CartView.tsx<br/><small>CartView, CartItemView</small>"]
    views --> ReceiptView["ReceiptView.tsx"]
    views --> home["home/<br/><small>HeaderPanel,<br/>ProductsPanel, PurchasesPanel</small>"]

    bridgeFw["wdc-cube-kotlin-remote-bridge-react (framework)<br/><small>bridge, ScopeCoordinator, FlushRequestContext, ReconnectController,<br/>DataSecurity, ViewBinding, ViewGarbageCollector, BaseViewClass</small>"]
    views --> bridgeFw
    indexTsx --> bridgeFw
```

## How It Works

### Lifecycle

1. **Bootstrap** (`index.tsx`): Creates the MUI theme, registers each view by the emitter of its scope (`bridge.register(LoginEmitter, LoginView)`) and renders `bridge.createBrowserView()`
2. **Connection** (`BrowserView`): On mount, calls `bridge.onStart()`, which opens the WebSocket
3. **Receiving scopes**: The backend sends the serialized scopes (`scopes`) over the WebSocket → the bridge's `ScopeCoordinator.applyScopes()` updates the `ViewBinding`s → React re-renders; the ids in `releasedViews` (views the server let go of) go to its `ViewGarbageCollector`, which drops each at once, or when it unmounts if it is still on screen
4. **Sending events**: User actions call the view's emitter (`this.send.onEnter(userName, password)`), which sets the event's form values and sends its code over the WebSocket; on the backend the view's scope runs the action the presenter bound with that code

### View Pattern

Each view is a class that extends the bridge's `BaseViewClass`, typed by the emitter of the scope it draws, and is registered with that emitter in `index.tsx`:

```typescript
export default class LoginView extends BaseViewClass<LoginEmitter> {
  override render({ className }: ViewProps): React.ReactNode {
    const { scope } = this // LoginState
    // ... rendering based on the scope received from the backend; a click calls this.send.onEnter(...)
  }
}
```

The bridge gives the view `this.send`, the emitter bound to it; registering a view with another scope's emitter does not compile. The panels of the Home (`HeaderPanel`, the product cards, the purchase rows) are `BasePanelClass`es drawn with their parent's scope, and make their own emitter.

- The **scope** (`scope`) comes from the backend (presenter); it is not managed locally
- `LoginState` and `LoginEmitter` are the **view contract**, generated from the scopes ([ADR 0086](../../../../../docs/adr/0086-the-remote-views-contract-is-generated-from-the-scopes.md)) into `src/scripts/generated/contract/`, one file per source file of scopes (`HomeScope.ts` holds the Home and its two panels): `XState` holds the scope's fields, typed and documented from the scope's KDoc; `XEmitter` has one method per event and the type of the scope's state (`declare readonly state: XState`), which sets the event's form values (a secret, the login's password, with `setSecretFormField`, which the bridge ciphers when the request goes out) and sends its code (`submitSilent` for an event the scope marks silent: the purchases panel's capacity), and the scope's `CLASS_ID`; beside each file, one with the ids alone (`HomeScope.id.ts`), for views that come on demand, which the Store has none of ([ADR 0205](../../../../../docs/adr/0205-the-contract-gives-each-scopes-id-apart-from-its-emitter.md)). No Store view writes an event code or a field name by hand (the browser view is the exception: its scope is the remote layer's, and the contract holds the Store's scopes); after a scope changes, `./gradlew :store-scripts:generateViewContract` writes the contract again, and `ViewContractTest` fails while the committed files differ from the scopes
- Each view is identified by a unique **CLASS_ID** (hash) that maps to a kind of scope on the backend (the `CLASS_ID` each scope declares, read by the remote host). A list of child views arrives as `<name>ViewIds` (the cart rows, `rowsViewIds`, each painted by `CartItemView`)

### WebSocket Communication

- **Protocol**: WebSocket with the `wdc` subprotocol
- **Keep-alive**: Automatic every 15 seconds to keep the connection alive
- **Reconnection**: Progressive backoff (2s, 4s, 6s, ... up to 120s) with an option to reconnect right away
- **Security**: Sensitive data encrypted with AES-256-GCM, with a key agreed on each connection by ECDH P-256 (see the bridge's README)
- **When the bridge stops**: the host refused the protocol version or the session id, or another tab took the session over (close code 4004). The bridge shows why in the browser's alert, whose OK reloads the page; `index.tsx` gives it the two texts from the catalog (`connection.outdatedPage`, `connection.replacedPage`). A page on plain HTTP works: the bridge then ciphers with its pure JavaScript cryptography, from the bridge's own `node_modules`, which the workspace's install puts in its folder
- **Alerts**: `BrowserView` shows the server's alert by its code: `-1` a text, `-2` an address that could not be reached. The Store's unexpected error is not an alert: `RootView` shows the root's `errorMessage` as a toast over the screen when `errorSeq` changes, one per error
- **Dialogs**: `RootView` draws the root's `dialogViewId` over its content, a modal: `ConfirmView` (vid `5d1c8e3a9f27`; "No" sends 2, "Yes" 1, Escape or a click outside is no) or `AlertView` (vid `a84f2b6c03d9`; "OK", Escape or a click outside sends 1), the framework's `ConfirmScope` and `AlertScope`. The title is the scope's, or the catalog's default (`dialog.confirmTitle`, `dialog.alertTitle…` by `severity`); the primary button has the focus

### Activity Indicator

The bridge sets `submitting` on the browser scope, and `BrowserView` shows a `LinearProgress` (MUI) at the top of the page during user submits. Characteristics:

- `position: fixed` — does not affect the layout
- 200ms delay — does not flicker on fast operations
- 15s timeout — clears itself if the response never arrives
- User actions only — the keep-alive is silent

## Import Aliases

- `@root/*` maps to `./src/scripts/*`.
- `wdc-cube-kotlin-remote-bridge` and `wdc-cube-kotlin-remote-bridge-react` map to the source entries of the two framework packages (`src/index.ts`, `src/index.tsx`).
- `react` and `react-dom` resolve from this client's `node_modules` (Vite's `dedupe`): the bridge packages' files, outside this folder, take their peer dependency from here (one copy of React for both). The bridge's own `node_modules` (its `@noble` packages and its tools) come from the workspace's install.

```typescript
import bridge, { BaseViewClass, type ViewProps } from 'wdc-cube-kotlin-remote-bridge-react'
import * as NumberUtils from '@root/utils/NumberUtils'
```

Configured in `vite.config.mts` (`resolve.alias`) and `tsconfig.json` (`paths`, for TypeScript and the IDE).

## Build Output

The page and its bundle (`index.html`, `assets/`), with what `public/` holds (`context.html`, the description the backend's landing page shows for this client), are written into the work directory's deployment, as a context of their own, which the build empties first:

```
fontes/work/deployment/remote.react.typescript/
```

The backend serves every folder of `deployment/` at its context, so this client is at `/remote.react.typescript/` (its name starts with `remote.`, so the remote host serves its session id, socket and downloads under it too). The bundle is generated, not versioned (the deployment's `.gitignore` excludes it): run `pnpm run build` after cloning and after changing the client, before starting the backend; without it, the backend starts without this client.

## Commands

The client is part of the repository's pnpm workspace (`fontes/pnpm-workspace.yaml`), with the bridge's packages
(`workspace:*`): one install, in `fontes/`, installs them all.

```bash
# Install dependencies (in fontes/)
pnpm install

# Development: builds again into the deployment on each change (reload the page)
pnpm run watch

# Production build
pnpm run build

# Remove what the build wrote (the deployment's remote.react.typescript/)
pnpm run clean

# Format code
pnpm run format

# Check formatting
pnpm run format:check
pnpm run lint               # Oxlint: the TypeScript rules and the rules of React hooks
pnpm run typecheck          # tsc, strict; the bundler does not check types
```

The client has no unit tests of its own: it is tested in a browser, with the other web clients, by the Playwright tests of [`br.com.wdc.kt.store.e2e`](../../../br.com.wdc.kt.store.e2e/) (`remote-typescript.spec.ts`, `remote-toast.spec.ts`, `portuguese.spec.ts`).
