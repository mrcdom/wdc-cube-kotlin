# remote-bridge

TypeScript client of the **remote Cube MVP** protocol: the browser side of the remote backend ([`framework-cube-remote-backend`](../remote.backend/)). The presenters run on the server; this package connects to it over WebSocket, does the security handshake, keeps the scopes the server publishes (each presenter's view state, serialized), follows the history, and sends the views' events and form fields back.

It depends on no UI technology: it never draws anything. Painting a scope is the job of a technology binding on top of it — [`wdc-cube-kotlin-remote-bridge-react`](../remote.bridge.typescript.react/) for React — or of a shell that talks to it directly. It knows nothing about any application either: which views exist and how they look belong to the shell (in this repository, the WDC Store client, [`remote.react.typescript`](../../../br.com.wdc.kt.store/br.com.wdc.kt.store.view.remote/remote.views/remote.react.typescript/)). The same protocol has a Kotlin/JS client, [`framework-cube-remote-bridge`](../remote.bridge.kotlin/).

The package name is `wdc-cube-kotlin-remote-bridge`, on npm from 0.6.0 (up to 0.5.0 it was `wdc-cube-remote-bridge`), with the framework's version (it speaks to that version's remote backend):

```bash
npm install wdc-cube-kotlin-remote-bridge
```

It ships as ES modules with their types (`lib/`, built from `src/` by `pnpm run build`). Its only dependencies are the `@noble` packages: it follows the browser's Back and Forward through the browser's `popstate`, with no history library. In this repository, the WDC Store client imports it from source instead, through a bundler alias (below), so a change to the bridge shows at once.

## Structure

```
src/
  index.ts                # Public entry
  ScopeCoordinator.ts     # Session id, handshake, history, view bindings, form fields, events
  BrowserHistory.ts       # The page's address in the browser's history: push, replace, the step back over the
                          # entries an address takes the place of (each entry keeps the 32 addresses before it)
  FlushRequestContext.ts  # The WebSocket, with two queues: the incoming messages, handled one at a time, and the
                          # outgoing flushes, sent one at a time; batches events and form fields, applies scopes and
                          # releasedViews, holds a pending navigation, keep-alive, the "submitting" flag
  ReconnectController.ts  # Reconnection with linear backoff: min(2000·n, 120000) ms
  DataSecurity.ts         # Key agreement (ECDH P-256 + HKDF) and AES-GCM for sensitive fields
  ClientStorage.ts        # What the page keeps for the application: sessionStorage and localStorage, under a namespace
  EncryptedLocalStorage.ts # The secure view: AES-GCM at rest, under a key the page cannot export (IndexedDB)
  ViewBinding.ts          # Holds one view's scope; calls its forceUpdate when a new scope arrives
  SecretValue.ts          # A form value to cipher when its request goes out
  ViewGarbageCollector.ts # Drops views the server released or that left the screen
  types.ts                # BrowserScope, FormMapType
  constants.ts            # Browser view id, keep-alive interval, PROTOCOL_VERSION, the close codes, the alerts'
                          # default texts
  utils/
    Base64.ts             # Standard Base64 through btoa/atob; invalid input throws
    UTF8.ts               # TextEncoder/TextDecoder helpers
    LangUtils.ts          # Small helpers (clearing an object)
test/
  browserGlobals.ts       # The few browser globals the bridge reads, for running it in Node
  remoteHost.ts           # The host's end of a fake connection, and its half of the cryptography
  ClientRunner.ts         # Runs a client fixture's steps against a page's bridge; the Solid bindings' test runs one too
  conformance.test.ts     # The shared client fixtures, with each channel cryptography
  coreWithoutReact.test.ts # The entry and what it imports import no React
```

## Integrating it

It has no peer dependency. Its only runtime dependencies, the `@noble` packages, resolve from its own `node_modules` (the workspace's install, `pnpm install` in `fontes/`), which also hold its tools for building, testing and linting. Because its files live outside the shell's folder, both the bundler and TypeScript must be told where to find it.

`vite.config.mts` of the shell (Vite):

```ts
resolve: {
  alias: [{ find: /^wdc-cube-kotlin-remote-bridge$/, replacement: '<path to this folder>/src/index.ts' }],
}
```

`tsconfig.json` of the shell:

```jsonc
"paths": {
  "wdc-cube-kotlin-remote-bridge": ["<path to this folder>/src/index.ts"]
}
```

A shell that uses a technology binding declares this package's alias too: the binding imports it as `wdc-cube-kotlin-remote-bridge`.

## Writing a binding for a UI library

A binding (or a shell) creates **one** `ScopeCoordinator` per page and drives it:

```ts
import { ScopeCoordinator, BROWSER_VSID, type BrowserScope } from 'wdc-cube-kotlin-remote-bridge'

// What the page keeps for the application goes under this prefix, apart from another page's on the same origin.
const coordinator = new ScopeCoordinator('my-app:')

// Drawing a view: its binding holds the scope the server last published.
const binding = coordinator.viewBinding(BROWSER_VSID) // created empty if no scope has arrived yet
binding.forceUpdate = () => repaint() // called on every new scope of this view
coordinator.viewGarbageCollector.mount(BROWSER_VSID) // the view is on screen
draw(binding.getScope() as BrowserScope)

// Opening the session (reads the hash, connects, sends the start event) and closing it.
coordinator.onStart()
coordinator.onStop()

// An event: queue the view's form fields, then submit.
coordinator.setFormField(vsid, 'p.userName', userName)
coordinator.setSecretFormField(vsid, 'p.password', password) // a secret: ciphered when its request goes out
coordinator.submit(vsid, ON_ENTER)
```

The view's lifecycle on the client:

- A scope field ending in `ViewId` holds the vsid of a child view (`"<viewId>:<instance>"`); a field ending in `ViewIds` holds a list of them. The binding picks how to draw each view id.
- `viewBinding(vsid)` gets or creates a view's binding; `findView(vsid)` gets a live one (`null` if the server released it).
- When a view enters the screen, call `viewGarbageCollector.mount(vsid)`; when it leaves, `viewGarbageCollector.unmount(vsid)`. The browser's view is never dropped. A view the server released (`releasedViews`, or left out of `activeViews` after a reconnection) is dropped at once, or when it leaves the screen if it is still on it. A view that leaves the screen without being released stays: the server is the one authority on which views exist ([ADR 0089](../../../../docs/adr/0089-the-host-says-which-views-exist.md)).

## API

| Member of `ScopeCoordinator` | What it does |
|---|---|
| `viewBinding(vsid)` / `findView(vsid)` | A view's binding, created if missing / a live view's binding, or `null` |
| `viewMap` | The bindings of the live views, by vsid |
| `viewGarbageCollector` | `mount(vsid)`, `unmount(vsid)`: see the lifecycle above |
| `setFormField(vsid, name, value)` / `setSecretFormField(vsid, name, value)` | Queues a value for the next event. A secret one (a password) is ciphered when its request goes out, with the key of the socket it goes on: sent again after a reconnection, it is ciphered again |
| `setField(vsid, name, value)` | What the user typed in a field of a view's form (a generated writer, ADR 0153): queued as `setFormField` is, and held in the view's `ViewBinding` under the field's name (`ViewBinding.setField`, which repaints; `null` takes it out), so a value the host writes back that differs from what was typed is a change the view sees. Kept by neither while the page is not connected |
| `submit(vsid, eventId)` | Sends an event; raises the `submitting` flag of the browser scope if it takes long. Returns whether it went: while the page is not connected (from a drop until a handshake is answered) it is refused, with the form fields set for it ([ADR 0148](../../../../docs/adr/0148-a-page-takes-no-event-while-its-connection-is-down.md)) |
| `submitSilent(vsid, eventId)` | Sends an event without the `submitting` flag; refused as `submit` is |
| `new ScopeCoordinator(storageNamespace?, options?)` | The page's coordinator; `storageNamespace` (default `''`) prefixes every key the page keeps in the browser's storage for the application. `options` (`BridgeOptions`) gives the texts of the browser's alert when the page stops — `outdatedMessage`, `takenOverMessage` and `insecureMessage`, English by default (`OUTDATED_MESSAGE`, `TAKEN_OVER_MESSAGE`, `INSECURE_MESSAGE`) — and `channelCrypto`, the channel's cryptography (by default Web Crypto where the page has it, else the pure JavaScript one) |
| `sessionStore` / `persistentStore` | What the page keeps for the application (`ClientStorage`: `get`, `set`, `remove`, `all`, `secure`): the tab's (`sessionStorage`) and the site's (`localStorage`); `persistentStore.secure` keeps its values ciphered at rest. The host reads them in the first message after each handshake and changes them in its answers (below) |
| `dataSecurity` | The session's cipher (`DataSecurity`), which the coordinator uses for the handshake and for the secret form values; `b64Cipher(text)` ciphers a value with the current socket's key (AES-GCM, Base64), waiting for the handshake if it has not completed |
| `connect()` | Reconnects now, without waiting for the backoff |
| `onStart()` / `onStop()` | Opens the session and listens to the browser's Back and Forward (`popstate`) / stops listening |
| `baseWebSocketUrl` | The WebSocket base URL |
| `outdated` | Whether the page stopped: the host refused its protocol version (or, twice, its session id), another connection took the session over, or the browser cannot make the key pair. Nothing more is sent, and the alert's OK reloads the page |
| `stop(reason)` | Stops the page (`StopReason`: `'outdated'`, `'takenOver'` or `'insecure'`): no more requests, no reconnection, and the browser's alert shows the text of that reason |
| `chooseFiles(files)` / `onFileProgress(listener)` | Keeps the files the user chose (`File` or `Blob`) and returns what an event sends of them (`ChosenFile`: `{id, name, size, type}`) / tells how each file the host reads goes out (`FileProgress`), returning what stops telling it. The React and Solid bindings expose both |
| `downloadUrl(download)` / `saveDownload(download)` | The address a download in a scope is fetched at, or `null` / saves it, or opens it when it is `inline`, once however often the view draws it |
| `decipherStorageDelta(delta)` / `storeDeciphered(entries)` / `applyStorageDelta(delta)` | What the host changed in the page's storage: deciphered with the key of the socket it came on (`DecipheredStorageEntry`), then kept in order; or both at once |

Also exported: `ViewBinding` (`getId()`, `getScope()`, `setScope(scope)`, `forceUpdate`), `PATCH` (the field `"~"` that marks a scope as a patch), `DataSecurity`, `BROWSER_VID` and `BROWSER_VSID` (the browser view, instance 0, root of every screen), the browser view's event codes `ON_START`, `ON_HISTORY_CHANGE`, `ON_ALERT_OK` and `ON_KEEP_ALIVE`, `CLIENT_ALERT_ID`, `PROTOCOL_VERSION`, the default texts `OUTDATED_MESSAGE`, `TAKEN_OVER_MESSAGE` and `INSECURE_MESSAGE`, the bridge's own keys of `sessionStorage` (`SESSION_ID_KEY`, `RELOADED_KEY`, `BRIDGE_SESSION_KEYS`), and the types `BridgeOptions`, `StopReason`, `DecipheredStorageEntry`, `BrowserAlert`, `BrowserScope`, `FormMapType`, `ViewGarbageCollector` and `ClientStorage`; for files, `ClientFiles`, `FILE_PIECE`, `fileFrame` and the types `ChosenFile`, `FileRequest`, `FileProgress` and `DownloadValue`.

## Protocol

- The session id is `<random>.<signature>` (Base62, signed by the host with HMAC-SHA256). A tab that holds none asks the host for its own (`GET /api/session/init`, answered `{"appId": …}`, each answer another) before it opens the socket, asking again up to 30 s apart while the host does not answer, and keeps it in `sessionStorage`, so a reload finds the same session. The page carries none: two tabs that load at the same instant never share one.
- The WebSocket opens at `ws(s)://<host>/dispatcher/<route>`, the route being the session id's part before the dot, subprotocol `wdc`. Its first message, the hello, carries the session id (`appId`, which never goes in a URL), the last processed request id, the current path, the client's public key for the handshake (`clientKey`), the protocol version (`protocol`, `PROTOCOL_VERSION`) and whether the page is a new one (`newPage`: `true` until the host answers one of the page's handshakes, since no request goes before that; `false` afterwards, so that a host does not take a page that reconnects before any answer for a new one and run its requests again); nothing else goes before the host answers it. The answer brings the host's key (`serverKey`) and version; the first message on the socket is that answer. A host that does not speak the version answers `unsupported-protocol`: the client stops (no more requests, no reconnection) and shows, in the browser's alert, that the page is out of date; the alert's OK reloads the page.
- Each request carries a `requestId`, the events as `"<vsid>:<eventId>"` and the queued form fields under each view's `vsid`. Requests not yet acknowledged are sent again after a reconnection, from the last one the host says it ran (the host runs a request once); secret form values are ciphered when they go out, with the key of the socket they go on.
- Each response carries the last processed `requestId` and, once the host has an address, the current `uri` (written to the hash; with `uriReplace` it takes the place of the current entry, and with `uriReplaceUnder` of the entries just before it of those places too: ADRs 0132 and 0144), the `scopes` (one per view, by id) and the `releasedViews` (views the server let go of, applied after the scopes).
- A response with `pending: true` (a load the screen waits for is still on its way) and a `uri` (it follows a step of the user's) is held, with the ones after it, and the page stays busy (`submitting`); they are drawn together, in order, when one without `pending: true` comes, after `PENDING_HOLD_MS` (1 s), or when the socket fails or closes. A load that only completes the screen is complementary and makes the host say nothing, so its response is drawn at once (ADR 0055). The request ids, the queue and the handshake are dealt with as each response arrives, held or not.
- **What the page keeps** goes to the host in the first message after each handshake — the requests that waited, or a keep-alive when none did, so that it always goes — as `storage`: `{"session": {…}, "persistent": {…}, "persistent-secure": {…}}`, the entries of `sessionStore`, `persistentStore` and `persistentStore.secure`, each value ciphered with the key of the socket it goes on; a scope with nothing kept is left out, and the field too when nothing is kept. Never in the hello. The host starts the session with that message: the answer to a session's first hello brings only its key and version, and the answer to the first message brings the address and the screen. A response may carry a `storage` of the same shape, what the host changed: each value is deciphered with the key of the socket it came on and kept, in order; `null` removes the key, and a value that does not decipher is refused (with a warning in the console).
- **Files.** A view hands the files the user chose to its emitter's sender (a `File` or a `Blob`): the coordinator keeps them (`chooseFiles`), and the event's form data says what they are, `{"id", "name", "size", "type"}`. When the host asks for one (`"fileRequests"`: `{"request", "id", "limit", "head"?}`), the coordinator answers at once, also while it holds a message, in binary frames on the same socket: four bytes (big-endian) with the length of a JSON header, the header (`{"request", "last"}`, or `{"request", "failed"}` with `tooLarge`, `unreadable` or `gone`), then a piece of at most 32 KiB (`FILE_PIECE`). A file sent whole is forgotten. A download in a scope (`{"name", "type", "url", "inline"?}`) is fetched at its `url`, relative to the session's dispatcher address (`downloadUrl`), for an hour.
- A scope field ending in `ViewId` references a child view, and one ending in `ViewIds` a list of them. A view goes only when the server releases it, and, if it is on screen, once it leaves the screen.
- Browser view events: `-1` start (with `p.path`, `ON_START`), `-2` history change (`ON_HISTORY_CHANGE`), `2` keep-alive (every 15 s, and when the page becomes visible again; `ON_KEEP_ALIVE`), and `1` the alert's OK (`ON_ALERT_OK`), which the shell sends; a stopped page reloads on it. The other events of the browser view are the shell's.
- The browser scope (`BrowserScope`) carries the content view (`contentViewId`), the alert, the reconnection state (`error`) and the activity flag (`submitting`); the client updates the last two itself.
- Close code `4001` means the host does not accept the session id (one it did not sign, or not of the socket's route): the client forgets the id it kept and reloads the page, which asks the host for another. Refused again before the host answered a handshake, it stops and shows that the page is out of date, instead of reloading forever.
- Close code `4002` means the host does not speak this page's version (it sent `unsupported-protocol` before): the page is out of date.
- Close code `4004` means another connection took the session over (another tab with the same session id): the client stops (no more requests, no reconnection, no reload) and says so in the browser's alert; the alert's OK reloads the page.
- Close code `1011` means the host could not make the session (its first navigation failed): the client connects again with the same id, as after a drop, and does not reload.
- Close code `4003` means the host has its most sessions alive: the client connects again later, as after a drop. A `503` to the request for an id is asked again, from 1 s and doubling up to 30 s, with a warning in the console.
- After a reconnection, the host lists once the views it still has (`activeViews`): the client drops the others (`viewGarbageCollector.active`), whose `releasedViews` went with the socket that dropped.
- Any other close is a connection that dropped (a browser may tell it twice, an error and then the close: it counts once): the client connects again, waiting `min(2000·n, 120000)` ms after the n-th failed attempt, and shows it on the browser scope's `error`. The count starts again only when the host answers past the handshake: the answer to a handshake alone does not.
- Without Web Crypto (a page on plain HTTP) the client makes its key with a pure JavaScript cryptography (`@noble/curves`, `@noble/hashes`, `@noble/ciphers`), with the same parameters: the session works as on HTTPS. Over plain HTTP that keeps the values from whoever only listens on the network, not from whoever can change the traffic (who can change the page's script itself), and nothing authenticates the host's key; TLS does. A key pair that could not be made at all stops the page, before the handshake: nothing more is sent, no reconnection, and the browser's alert shows `insecureMessage` (default `INSECURE_MESSAGE`, English).

The full specification, and the shared fixtures, are in [conformance/](../conformance/README.md).

## Tests

In this repository the package is part of the pnpm workspace (`fontes/pnpm-workspace.yaml`; `pnpm install` in `fontes/` installs it). `pnpm test` runs, in Node (Vitest, with the few browser globals the bridge reads, `browserGlobals.ts`, and a fake WebSocket), the shared client fixtures of [conformance/client](../conformance/client/) against this client, once with each channel cryptography (Web Crypto, and the pure JavaScript one; a fixture of a page without Web Crypto runs with the latter only). It also runs the tests of `ViewBinding`, of Base64 and of the channel's two cryptographies against each other (`channelCrypto.test.ts`), the reconnection (`reconnectController`), the handshakes (`dataSecurity`), the key kept at rest (`encryptedLocalStorage`, with `fake-indexeddb`), the connection's life around the handshake (`bridgeSession`, with the fake host of `remoteHost.ts`), and a check that the entry and what it imports import no React (`coreWithoutReact`). Its one runtime dependency is the `@noble` packages, the cryptography of a page on plain HTTP; the rest it installs is for building, testing and linting, and a shell still gives the bridge its peer dependencies.

Other commands: `pnpm run build` (compiles `src/` to `lib/`), `pnpm run typecheck` (`tsc` over `src/`, then over the tests with Node's types, `test/tsconfig.json`), `pnpm run lint` (Oxlint), `pnpm run format:check` (Prettier). `node ../scripts/verify-npm.mjs` packs this package and its React and Solid bindings with pnpm, installs them with npm in a folder outside the repository, type-checks a consumer against the published types and imports the three in Node.

## Security

1. **Handshake.** Every time the WebSocket opens, the client makes an ephemeral ECDH P-256 key pair (with Web Crypto, its private key not extractable; on a page on plain HTTP, which has no Web Crypto, with the `@noble` packages, the same parameters — see [ADR 0075](../../../../docs/adr/0075-a-page-on-plain-http-ciphers-with-pure-javascript.md) for what that does not protect) and sends its public key, Base64 SPKI, as `clientKey` in the hello. The host answers with its own public key as `serverKey`. The client and the host each derive the AES-256-GCM key from the ECDH shared secret with HKDF-SHA256, salt = the session id (UTF-8), info = `wdc-cube-remote/aes-256-gcm/v1`. Neither side keeps a long-lived key for this, so a recorded session cannot be deciphered later (forward secrecy). A reconnection makes a new pair and a new key; values ciphered with the old one are no longer valid.
2. **Sensitive data.** Form values set as secret (`setSecretFormField(vsid, name, value)`: the password at login, for instance) are ciphered with `dataSecurity.b64Cipher()` when their request goes out, and travel encrypted with the key of the socket they go on, each with a random 12-byte IV of its own in front of it: `Base64(IV ‖ ciphertext and tag)`. Reusing one IV with the same GCM key would let whoever sees two values learn their XOR and forge tags. The server decrypts them (`RemoteDataSecurity`). Requests wait for the answer to the socket's handshake, and a secret waits for the key that answer brings; `b64Cipher` rejects if no handshake completes in 15 s.
3. **What the page keeps at rest.** `persistentStore.secure` (`EncryptedLocalStorage`) keeps each value in `localStorage` under `<namespace>sec.<key>`, as `Base64(IV ‖ ciphertext and tag)`, AES-256-GCM with a new random IV per write, under a key made with `extractable: false` and kept in the origin's IndexedDB (database `_sec`): a script that runs in the page can use the page to read the values, but cannot take the key nor read them where they are kept. Without IndexedDB or Web Crypto the values live in memory only. The format is the one `BrowserClientStorage` (`framework-commons`) writes, so the Kotlin bridge reads what this one kept under the same namespace, and back. The plain views leave the secure view's keys out of `all()`, and, in an empty namespace, the bridge's own (the tab's session id): the host neither receives them nor may change them.
4. **Signatures.** The bridge uses no cookie. The host signs the session id and the addresses it writes to the history with HMAC-SHA256; the client only carries the signatures.
