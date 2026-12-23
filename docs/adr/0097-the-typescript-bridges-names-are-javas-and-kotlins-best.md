# 0097. The TypeScript bridge's names are the best of Java's and Kotlin's

- **Date:** 2026-12-23
- **Status:** Accepted; amends [0022](0022-remote-alerts-in-the-users-language.md) (how a page gives the bridge its texts), [0083](0083-the-remote-host-and-clients-take-the-java-frameworks-details.md) and [0096](0096-the-core-and-the-remote-view-follow-javas-on-what-is-not-platform.md) (how the page stops), and [0089](0089-the-host-says-which-views-exist.md) (what the collector hears)

## Context

Both frameworks ship a TypeScript client of the remote view: here `wdc-cube-remote-bridge` (the protocol's client, with no UI technology) and `wdc-cube-remote-bridge-react` (its React bindings); in Java a single package, `wdc-cube-remote-bridge-react` (in `remote.bridge.react`). They speak the same protocol and run the same conformance fixtures, but the comparison of 2026-12-23 found that their names differed in 19 places, and that each had members the other lacked. [ADR 0085](0085-one-name-for-each-public-concept-in-both-frameworks.md) settled the names of the framework's Kotlin and Java code. The project owner approved one table for the TypeScript bridges too: for each name, the one that says better what the thing does, whichever side it came from.

On the Kotlin side, the table changes:

- **How a page makes its bridge.** The React bindings had three setters for the alerts' texts and one for the storage's namespace, with an order to keep: `setStorageNamespace` threw once the bridge was in use, and a setter of a text put it in use. Java has one `configure(namespace, options)`.
- **How the page stops.** The coordinator had `markOutdated()`, `markTakenOver()` and `markInsecure()`, with public, mutable fields for the texts. Java has one method with a reason (`markOutdated(reason)`, which shows the alert through `showOutdated`), and its texts are given once.
- **What the React bindings are called.** `ReactViews` had `register`, `create` and `useBinding`, behind the facade's `registerView`, `createView` and `bindView`. The hook returned `binding`, and a view class held it in `binding`. The class it holds is `ViewBinding`.
- **What leaves the screen.** The collector heard `mark(binding)`; the fixtures' step is `unmount`, with a vsid.
- **The storage's delta.** `decipherStorage`, `keep` and `StorageEntry` named less than Java's `decipherStorageDelta`, `storeDeciphered` and `DecipheredStorageEntry`. Java also has `applyStorageDelta`, the two at once.
- **The history.** The coordinator listened to the browser's Back and Forward through the `history` package, a peer dependency, and compared the path it built from the hash. Java listens to `popstate` and reads the hash.
- **What only Java had.** The browser view's event codes (`ON_START`, `ON_HISTORY_CHANGE`, `ON_ALERT_OK`, `ON_KEEP_ALIVE`) and `CLIENT_ALERT_ID`, where Kotlin wrote numbers, and the Store declared `ON_ALERT_OK` itself. Also the type `BrowserAlert`, with an alert that may be `null`, `ViewBinding.PATCH`, and the exported `BridgeOptions` and `StopReason`.
- **The order of the start.** Kotlin connected and then queued the start (`-1`). Java queues it and then connects, after the page's secure storages are read and the tab has its session id.
- **The stop itself.** Java's stop also clears the browser scope's activity flag; Kotlin's cleared the reconnection error (through the reconnection's `reset`) but left the flag, and in both bridges a keep-alive already sent could still answer and a second reason could replace the first.

## Decision

- **A page configures its bridge before its first use** (React bindings): `bridge.configure(storageNamespace = '', options?)`, where `options` is `BridgeOptions` — `outdatedMessage`, `takenOverMessage`, `insecureMessage` and `channelCrypto`. The bridge is still made at its first use, so importing the package does nothing, and a `configure` after that throws. `setStorageNamespace`, `setOutdatedMessage`, `setTakenOverMessage` and `setInsecureMessage` are gone. `new ScopeCoordinator(storageNamespace, options)` takes the same `BridgeOptions`, and its texts are private.
- **The page stops by one method**, `stop(reason)`, with `StopReason` = `'outdated' | 'takenOver' | 'insecure'` (Java's `'replaced'` becomes `'takenOver'`, as its text is already `TAKEN_OVER_MESSAGE` on both sides; the close code stays `CLOSE_SESSION_REPLACED`). A page stops once: the first reason stays. The stop halts the keep-alives and cancels the one in flight, forgets the user's requests, clears the browser scope's `error` and `submitting`, and shows the reason's text as the alert `CLIENT_ALERT_ID`. The Kotlin/JS bridge, whose `start`/`stop` are the page's own, keeps its names (`markOutdated()`, `markTakenOver()` and `markInsecure()`, each calling its private `stop(message)`), and does the same: an early return, then `RequestChannel.halt()` and the reconnection's `reset`.
- **The React bindings' names are the facade's**: `ReactViews.registerView`, `createView` and `bindView`; the hook returns `{ scope, viewBinding }`, and `BaseViewClass` holds `viewBinding`.
- **The collector hears `unmount(vsid)`**, the fixtures' word. It never drops the browser's view, released or unmounted, so a binding calls it with no test of its own. The Kotlin/JS collector keeps `mark(binding)`, reached through `RemoteBridge.unmounted(binding)`, and now skips the browser's view when the host releases it too.
- **The storage's delta is `decipherStorageDelta`, `storeDeciphered` and `applyStorageDelta`**, with `DecipheredStorageEntry`, whose field stays `store`, as `sessionStore` and `persistentStore` say.
- **The coordinator listens to `popstate`** and reads the hash, as Java does. `pushState` and `replaceState` fire none, so the page's own changes of address are not taken for a Back. The `history` package is gone from both packages and from the Store's view.
- **The core exports what a page or a binding needs**: the browser view's event codes, `CLIENT_ALERT_ID`, `BrowserAlert`, `ViewBinding.PATCH` (a static of the class here, a module constant in Java), `BridgeOptions`, `StopReason`, `DecipheredStorageEntry`, and the bridge's own keys of `sessionStorage` (`SESSION_ID_KEY`, `RELOADED_KEY`, `BRIDGE_SESSION_KEYS`). Java's entry exports less, and has no constants for the two keys: the report asks for them. The Store imports `ON_ALERT_OK` and `CLIENT_ALERT_ID`.
- **The start queues `-1` and then connects**, after the secure storages are read and the tab has its id, as in Java. The request waits for the handshake either way: the fixtures pass in both orders.
- **The rest of the table is Java's to do**: `getScope`/`setScope` for its `getValues`/`setValues`, `baseWebSocketUrl` for its misspelled `baseWebSocketUtl`, `storageNamespace` for `syncNamespace`, `startHandshake`, `sessionId` for `appId`, `PROTOCOL_VERSION` in `constants.ts`, the keys as constants, `SecretValue` in its own file, the test helpers' names and the paths without `bridge/`. Java also gains `findView`, `sessionInvalid`/`sessionAccepted`, the view classes in the package, the export of `IViewFactory`, and the split into two packages. The next report to Java asks for them.

## Consequences

- A page that set its storage's namespace or its texts calls `configure` instead, before anything else uses the bridge. A text can no longer change after the bridge is made.
- The core needs no `history` package: one dependency fewer, for the bridge and for each page that bundles it.
- A view class that read `this.binding` reads `this.viewBinding`. None of the Store's did.
- A binding of another UI technology calls `unmount(vsid)` and needs no binding at hand to report a view leaving the screen.
- With Java's side of the table done, the two TypeScript bridges have one name for each thing, and a fixture runner of one reads as the other's.
