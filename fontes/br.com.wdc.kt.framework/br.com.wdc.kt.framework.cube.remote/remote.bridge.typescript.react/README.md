# remote-bridge-react

React bindings for the TypeScript client of the **remote Cube MVP** protocol, [`wdc-cube-kotlin-remote-bridge`](../remote.bridge.typescript/). The client does the protocol — WebSocket, security handshake, scopes, history, events — and draws nothing; this package draws its views with React: which component paints each view id, the hooks that bind a component to its scope, and base classes for views written as classes. The protocol itself (messages, events, security) is described in the [client's README](../remote.bridge.typescript/README.md).

It knows nothing about any application: which views exist, how they look and what they say belong to the React shell that consumes it (in this repository, the WDC Store client, [`remote.react.typescript`](../../../br.com.wdc.kt.store/br.com.wdc.kt.store.view.remote/remote.views/remote.react.typescript/)). The Kotlin/JS counterpart is [`framework-cube-remote-bridge-react`](../remote.bridge.kotlin.react/).

The package name is `wdc-cube-kotlin-remote-bridge-react`, on npm from 0.6.0 (up to 0.5.0 it was `wdc-cube-remote-bridge-react`), with the framework's version:

```bash
npm install wdc-cube-kotlin-remote-bridge-react wdc-cube-kotlin-remote-bridge react
```

It ships as ES modules with their types; its peers are `react` and `wdc-cube-kotlin-remote-bridge`. Importing it does nothing by itself: the bridge object makes its coordinator on first use, in the browser. In this repository, the WDC Store client imports it from source instead, through a bundler alias (below).

## Structure

```
src/
  index.tsx        # Public entry: the bridge object, the classes and types, and what a shell needs from the client
  Bridge.tsx       # The bridge object (default export): the API views and shells call; makes the coordinator on first use
  ReactViews.ts    # The view factories by view id, and the hook behind bindView
  ViewClasses.tsx  # BaseViewClass and BasePanelClass: views and panels written as classes
  types.ts         # ViewProps, IViewFactory
test/
  reactViews.test.ts  # bindView and the collector, with React's hooks stood in for
vitest.config.ts   # jsdom
```

## Integrating it in a React shell

From source (as the WDC Store client does), the package's own `node_modules` are only for building and linting it. Its runtime dependencies are **peer dependencies**: `react`, and the protocol client `wdc-cube-kotlin-remote-bridge`. React resolves in the shell, and the protocol client's own dependencies in its folder. Because the packages' files live outside the shell's folder, both the bundler and TypeScript must be told where to find them and where their peer dependencies are.

`vite.config.mts` of the shell (Vite):

```ts
resolve: {
  alias: [
    { find: /^wdc-cube-kotlin-remote-bridge-react$/, replacement: '<path to this folder>/src/index.tsx' },
    { find: /^wdc-cube-kotlin-remote-bridge$/, replacement: '<path to remote.bridge.typescript>/src/index.ts' },
  ],
  // React from the shell's node_modules, one copy in the bundle
  dedupe: ['react', 'react-dom'],
}
```

`tsconfig.json` of the shell:

```jsonc
"paths": {
  "wdc-cube-kotlin-remote-bridge-react": ["<path to this folder>/src/index.tsx"],
  "wdc-cube-kotlin-remote-bridge": ["<path to remote.bridge.typescript>/src/index.ts"],
  "react": ["./node_modules/@types/react"]
}
```

The peer aliases also make sure the bindings and the shell share one copy of React. The shell imports only `wdc-cube-kotlin-remote-bridge-react`: it re-exports what a shell needs from the client.

Bootstrap: register each view by the emitter of the scope it draws, and render the browser view, the root of every screen.

```tsx
import bridge, { BrowserEmitter } from 'wdc-cube-kotlin-remote-bridge-react'

bridge.register(BrowserEmitter, BrowserView)
bridge.register(LoginEmitter, LoginView)
bridge.register(CartEmitter, CartView) /* , ... */

root.render(bridge.createBrowserView())
```

The shell supplies the browser view itself (registered with `BrowserEmitter`, whose `CLASS_ID` is `BROWSER_VID` and whose `onAlertOk()` answers the alert): it calls `bridge.onStart()` when mounted and `bridge.onStop()` when unmounted, draws `scope.contentViewId`, and shows the alert, the reconnection state (`scope.error`) and the activity indicator (`scope.submitting`) as it likes.

A view is a class typed by the emitter of the scope it draws. An emitter is a class with the scope's `CLASS_ID`, one method per event, and the type of the scope's state (`declare readonly state: LoginState`); a generated view contract supplies them. The bridge gives the view its scope, typed by that state, and `this.send`, the emitter bound to the view. A view class registered with another scope's emitter does not compile:

```tsx
import { BaseViewClass, type ViewProps } from 'wdc-cube-kotlin-remote-bridge-react'

export default class LoginView extends BaseViewClass<LoginEmitter> {
  override render({ className }: ViewProps) {
    const { scope } = this // LoginState
    // ... draw the scope; on submit:
    // this.send.onEnter(userName, password)
  }
}
```

A function component binds itself the same way: `const { scope, send } = bridge.bindView(props, LoginEmitter)`. A panel, a piece of a view drawn with its parent's scope, is a `BasePanelClass` turned into a component with `BasePanelClass.FC`; it is not registered.

### Views that come on demand

A page with many screens can bring each module's views in a script of their own. Register a `React.lazy` component inside a `Suspense`, under the scope's id alone: `CartScope.id.ts`, beside the emitter's file, imports nothing, so the emitter comes with the view ([ADR 0205](../../../../docs/adr/0205-the-contract-gives-each-scopes-id-apart-from-its-emitter.md)).

```tsx
import React from 'react'
import bridge, { type ViewProps } from 'wdc-cube-kotlin-remote-bridge-react'
import { CartId } from './generated/contract/presenter/restricted/cart/CartScope.id'

const Cart = React.lazy(async () => ({ default: (await import('./views/cart')).CartView }))

bridge.register(CartId, (props: ViewProps) => (
  <React.Suspense fallback={<progress />}>
    <Cart {...props} />
  </React.Suspense>
))
```

- **While the script comes**, the bridge keeps the scope and applies the host's changes to it. The view starts from its latest state.
- **When the script does not come** (the connection failed, or a new version of the page took the file away), `React.lazy` throws. The page answers with an error boundary of its own, or by catching the failed `import`.
- **The view is a function component.** A `BaseViewClass` is bound when it is registered under its emitter, so it comes with the page.

## API

The default export, `bridge`:

| Method | What it does |
|---|---|
| `register(Emitter, View)` / `register(viewId, View)` | Registers a view, a class or a function component, under the `CLASS_ID` of its emitter (or a view id, for a function component: one that comes on demand, or a scope with no emitter), memoized: a parent's repaint does not repaint its children |
| `registerView(viewId, factory)` | Registers a view with a factory of your own |
| `createBrowserView()` | The root element: the browser view, instance 0 |
| `createView(vsid, props?)` | The element of a view the server referenced (`null` for an empty id) |
| `bindView(props, Emitter)` / `bindView<T>(vsid)` | Hook: binds a function component to its scope; returns `{ scope, viewBinding }`, and with the emitter also `send`, the emitter bound to the view, with `scope` typed by its state |
| `setFormField(vsid, name, value)` / `setSecretFormField(vsid, name, value)` | Queues a value for the next event of that view. A secret one (a password) goes ciphered with the key of the socket it is sent on (ECDH handshake, AES-GCM, Base64, a new random IV per value): ciphered when its request goes out, so a request sent again after a reconnection is ciphered with the new key |
| `setField(vsid, name, value)` | What the user typed in a field of a view's form (the generated writers call it, ADR 0153): queued for the next event of the page, as `setFormField` is, and held in the view's scope under the field's name, which repaints the view; `null` takes it out. A view binds the field directly (`value={scope.street}`, `onInput={(e) => send.street(e.currentTarget.value)}`). Kept by neither while the page is not connected |
| `submit(vsid, eventId)` | Sends an event; shows the activity indicator if it takes long. Returns whether it went: while the page is not connected it is refused, with the form fields set for it ([ADR 0148](../../../../docs/adr/0148-a-page-takes-no-event-while-its-connection-is-down.md)) |
| `submitSilent(vsid, eventId)` | Sends an event without the activity indicator; refused as `submit` is |
| `configure(storageNamespace?, options?)` | How the page's bridge is made, before anything else uses it: the prefix of the keys this page keeps in the browser's storage for the application, apart from another page's on the same origin (`''` by default), and `BridgeOptions` — the texts of the browser's alert when the host refuses the protocol version (`outdatedMessage`), when another tab or window took this page's session over (`takenOverMessage`) and when the browser cannot make the key pair of the connection (`insecureMessage`), English by default, and the channel's cryptography (`channelCrypto`). The coordinator, and the page's storage, are made at the first use, and a later call throws |
| `connect()` | Reconnects now, without waiting for the backoff |
| `isStopped()` | Whether the page stopped (out of date, taken over, the session unknown again, no key pair): the browser's alert `-1` is then the bridge's own text; otherwise it is the host's unexpected error, whose argument is the cause's message ([ADR 0083](../../../../docs/adr/0083-details-of-the-remote-host-and-clients.md)) |
| `onStart()` / `onStop()` | Opens the session and listens to the browser's Back and Forward (`popstate`) / stops listening |
| `chooseFiles(files)` / `onFileProgress(listener)` | Keeps the files a view chose until the host asks for them, and answers what the event sends (`ChosenFile[]`; the generated emitter calls it) / tells how far each file went ([ADR 0135](../../../../docs/adr/0135-files-go-over-the-remote-channel.md)) |
| `downloadUrl(download)` / `saveDownload(download)` | The address of a download a scope holds, for a link / saves it once, as the browser downloads a file |
| `getScope<T>(vsid)` / `getBaseUrl()` | The current scope of a view / the WebSocket base URL |

Also exported: `BaseViewClass`, `BasePanelClass`, `BrowserEmitter` and the types `ViewProps`, `IViewFactory`, `EmitterClass` and `StateOf`; and, re-exported from `wdc-cube-kotlin-remote-bridge`, `BROWSER_VID`, `BROWSER_VSID`, `CLIENT_ALERT_ID`, `ON_ALERT_OK`, `OUTDATED_MESSAGE`, `ViewBinding` and the types `BridgeOptions`, `BrowserAlert` and `BrowserScope`. A view class (`BaseViewClass`) has its binding in `viewBinding`.

The three texts of `configure` are the ones the bridge shows when it stops — nothing more is sent, and the alert's OK reloads the page; a shell that translates its texts sets them before it renders. The protocol's close codes and what the client does on each are in the [client's README](../remote.bridge.typescript/README.md#protocol).

`bindView` sets the binding's `forceUpdate` to repaint the component and tells the client's collector when the view enters and leaves the screen. Everything else delegates to the client's `ScopeCoordinator`, of which the bridge creates one per page.

## Commands

In this repository the package is part of the pnpm workspace (`fontes/pnpm-workspace.yaml`), and links the core by `workspace:*`: `pnpm install` in `fontes/`, then `pnpm run build` (compiles the client, then `src/` to `lib/`), `pnpm run typecheck` (`tsc` over `src/` and over the tests), `pnpm run lint` (Oxlint, with the rules of React hooks) and `pnpm run format:check` (Prettier). `pnpm test` (Vitest, in jsdom, after building the client) binds views with React's hooks stood in for: a view the host released can't be bound again, and a view released while on screen goes when it leaves it (`test/reactViews.test.ts`). The protocol is tested in the client (`pnpm test` there), and the bindings in a real browser by the browser tests of the WDC Store (`br.com.wdc.kt.store.e2e`).
