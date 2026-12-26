# 0097. The TypeScript bridge's names are the clearest

- **Date:** 2026-12-23
- **Status:** Accepted; amends [0022](0022-remote-alerts-in-the-users-language.md) (how a page gives the bridge its texts), [0083](0083-details-of-the-remote-host-and-clients.md) and [0096](0096-the-core-and-the-remote-view-take-the-better-form.md) (how the page stops), and [0089](0089-the-host-says-which-views-exist.md) (what the collector hears); amended by [0104](0104-a-sessions-life-is-the-registrys-and-the-host-fixtures-run-over-the-socket.md) (`PATCH` is a constant of the package, no longer `ViewBinding.PATCH`) and by [0126](0126-the-typescript-bridges-packages-are-named-for-this-project.md) (the packages' npm names) and by [0127](0127-a-view-is-registered-and-bound-by-its-scopes-emitter.md) (a view is registered and bound by its emitter)

## Context

The framework ships a TypeScript client of the remote view: `wdc-cube-remote-bridge` (the protocol's client, with no UI technology) and `wdc-cube-remote-bridge-react` (its React bindings). A review of 2026-12-23 found names that said less than they could, and members that a page or a binding needs but the core did not have. [ADR 0085](0085-one-name-for-each-public-concept.md) settled the names of the framework's Kotlin code. The project owner approved one table for the TypeScript bridge too: for each name, the one that says better what the thing does.

The table changes:

- **How a page makes its bridge.** The React bindings had three setters for the alerts' texts and one for the storage's namespace, with an order to keep: `setStorageNamespace` threw once the bridge was in use, and a setter of a text put it in use. One `configure(namespace, options)` needs no order.
- **How the page stops.** The coordinator had `markOutdated()`, `markTakenOver()` and `markInsecure()`, with public, mutable fields for the texts. One method with a reason is enough, and the texts can be given once.
- **What the React bindings are called.** `ReactViews` had `register`, `create` and `useBinding`, behind the facade's `registerView`, `createView` and `bindView`. The hook returned `binding`, and a view class held it in `binding`. The class it holds is `ViewBinding`.
- **What leaves the screen.** The collector heard `mark(binding)`; the fixtures' step is `unmount`, with a vsid.
- **The storage's delta.** `decipherStorage`, `keep` and `StorageEntry` named less than `decipherStorageDelta`, `storeDeciphered` and `DecipheredStorageEntry` would, and nothing did the two at once.
- **The history.** The coordinator listened to the browser's Back and Forward through the `history` package, a peer dependency, and compared the path it built from the hash.
- **What the core did not have.** The browser view's event codes (`ON_START`, `ON_HISTORY_CHANGE`, `ON_ALERT_OK`, `ON_KEEP_ALIVE`) and `CLIENT_ALERT_ID`: the bridge wrote numbers, and the Store declared `ON_ALERT_OK` itself. Also the type `BrowserAlert`, with an alert that may be `null`, `ViewBinding.PATCH`, and exported types for the options and the reasons to stop.
- **The order of the start.** The bridge connected and then queued the start (`-1`).
- **The stop itself.** The stop cleared the reconnection error (through the reconnection's `reset`) but left the browser scope's activity flag, a keep-alive already sent could still answer, and a second reason could replace the first.

## Decision

- **A page configures its bridge before its first use** (React bindings): `bridge.configure(storageNamespace = '', options?)`, where `options` is `BridgeOptions` — `outdatedMessage`, `takenOverMessage`, `insecureMessage` and `channelCrypto`. The bridge is still made at its first use, so importing the package does nothing, and a `configure` after that throws. `setStorageNamespace`, `setOutdatedMessage`, `setTakenOverMessage` and `setInsecureMessage` are gone. `new ScopeCoordinator(storageNamespace, options)` takes the same `BridgeOptions`, and its texts are private.
- **The page stops by one method**, `stop(reason)`, with `StopReason` = `'outdated' | 'takenOver' | 'insecure'` (`'takenOver'`, as its text is already `TAKEN_OVER_MESSAGE`; the close code stays `CLOSE_SESSION_REPLACED`). A page stops once: the first reason stays. The stop halts the keep-alives and cancels the one in flight, forgets the user's requests, clears the browser scope's `error` and `submitting`, and shows the reason's text as the alert `CLIENT_ALERT_ID`. The Kotlin/JS bridge, whose `start`/`stop` are the page's own, keeps its names (`markOutdated()`, `markTakenOver()` and `markInsecure()`, each calling its private `stop(message)`), and does the same: an early return, then `RequestChannel.halt()` and the reconnection's `reset`.
- **The React bindings' names are the facade's**: `ReactViews.registerView`, `createView` and `bindView`; the hook returns `{ scope, viewBinding }`, and `BaseViewClass` holds `viewBinding`.
- **The collector hears `unmount(vsid)`**, the fixtures' word. It never drops the browser's view, released or unmounted, so a binding calls it with no test of its own. The Kotlin/JS collector keeps `mark(binding)`, reached through `RemoteBridge.unmounted(binding)`, and now skips the browser's view when the host releases it too.
- **The storage's delta is `decipherStorageDelta`, `storeDeciphered` and `applyStorageDelta`**, with `DecipheredStorageEntry`, whose field stays `store`, as `sessionStore` and `persistentStore` say.
- **The coordinator listens to `popstate`** and reads the hash. `pushState` and `replaceState` fire none, so the page's own changes of address are not taken for a Back. The `history` package is gone from both packages and from the Store's view.
- **The core exports what a page or a binding needs**: the browser view's event codes, `CLIENT_ALERT_ID`, `BrowserAlert`, `ViewBinding.PATCH` (a static of the class), `BridgeOptions`, `StopReason`, `DecipheredStorageEntry`, and the bridge's own keys of `sessionStorage` (`SESSION_ID_KEY`, `RELOADED_KEY`, `BRIDGE_SESSION_KEYS`). The Store imports `ON_ALERT_OK` and `CLIENT_ALERT_ID`.
- **The start queues `-1` and then connects**, after the secure storages are read and the tab has its id. The request waits for the handshake either way: the fixtures pass in both orders.
- **The rest of the table keeps the bridge's names and forms**: `getScope`/`setScope`, `baseWebSocketUrl`, `storageNamespace`, `startHandshake`, `sessionId`, `PROTOCOL_VERSION` in `constants.ts`, the keys as constants, `SecretValue` in its own file, the test helpers' names and the paths without `bridge/`; also `findView`, `sessionInvalid`/`sessionAccepted`, the view classes in the package, the export of `IViewFactory`, and the split into two packages.

## Consequences

- A page that set its storage's namespace or its texts calls `configure` instead, before anything else uses the bridge. A text can no longer change after the bridge is made.
- The core needs no `history` package: one dependency fewer, for the bridge and for each page that bundles it.
- A view class that read `this.binding` reads `this.viewBinding`. None of the Store's did.
- A binding of another UI technology calls `unmount(vsid)` and needs no binding at hand to report a view leaving the screen.
