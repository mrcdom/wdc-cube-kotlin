# framework-cube-remote-bridge

The client of the remote Cube backend ([`framework-cube-remote-backend`](../remote.backend/)), in Kotlin, compiled to JavaScript by the Kotlin toolchain: the presenters run on the server, and a browser page written in Kotlin paints the scopes they show. It speaks the same protocol as the [TypeScript bridge](../remote.bridge.typescript/) and uses no UI technology: the React bindings are [`framework-cube-remote-bridge-react`](../remote.bridge.kotlin.react/), and any other UI library (Compose HTML, plain DOM) can bind the same way.

Kotlin/JS (browser) only. Gradle: `implementation("io.github.mrcdom.wdc.kt:framework-cube-remote-bridge:0.5.0")`, in a `js { browser() }` source set. It brings `kotlinx-coroutines` and [`framework-commons`](../../br.com.wdc.kt.framework.commons/) (for `ClientStorage` and `BrowserClientStorage`).

## How a client uses it

```kotlin
// one per page: asks the host for a session id if the tab holds none; what the page keeps for the application goes under
// its namespace, apart from another page's on the same origin
val bridge = RemoteBridge(storageNamespace = "my-app:")

// a view of any UI library: draw the scope, repaint when it changes, mark it on and off screen
val binding = bridge.bindingOf(vsid)
binding.onChange = { repaint(binding.scope) }
bridge.mounted(vsid)          // … and bridge.unmounted(binding) when it leaves the screen

// what the user does
bridge.setFormField(vsid, "p.userName", userName)
bridge.setSecretFormField(vsid, "p.password", password)  // ciphered when it goes out
bridge.submit(vsid, 1)

bridge.start()                // the handshake, then the address in the page's hash
```

## Main classes

| Class | Responsibility |
|-------|----------------|
| `RemoteBridge` | One per page. Holds the session id, kept in `sessionStorage` for reloads; a tab that holds none asks the host for its own (`/api/session/init`) before it connects, retrying up to 30 s apart. In an empty namespace, the host neither receives the bridge's own keys nor may change them, and the application's `set` and `remove` of them are refused, with a warning. A `4001` reloads the page only when it comes from the current socket, and a message that is no JSON object is discarded ([ADR 0083](../../../../docs/adr/0083-the-remote-host-and-clients-take-the-java-frameworks-details.md)). It also holds the history (the page's hash, signed by the host) and each view's binding (`bindingOf`, `scopeOf`, `mounted`/`unmounted`, `hold`/`release`). Form data goes in with `setFormField`, events with `submit`/`submitSilent`; a field set with `setSecretFormField` (a password) is ciphered when its request goes out, with the key of the socket it goes on. `PROTOCOL_VERSION` goes in the handshake; when the host refuses it, `outdated` turns true, the bridge stops — nothing more is sent, no reconnection — and the browser's alert shows `outdatedMessage` (default `OUTDATED_MESSAGE`, English; an application may give a translation); the alert's OK reloads the page. It stops the same way, with `takenOverMessage` (default `TAKEN_OVER_MESSAGE`), when the host closes its socket with `4004` (another tab took the session over), and as out of date when it closes it with `4002` (a version it does not speak). A page without Web Crypto (plain HTTP) makes its key with the pure JavaScript cryptography of the `@noble` packages (`ChannelCrypto`), the TypeScript bridge's, with the same parameters. A browser that cannot make the key pair at all stops the same way, before the handshake, with `insecureMessage` (default `INSECURE_MESSAGE`). When the host closes the socket with `4001` (it does not accept the session id), the bridge forgets the id and reloads the page, which asks the host for another; refused again before the host answered a handshake, it stops as out of date instead of reloading forever. What the page keeps for the application is `sessionStore()` (the tab's, `sessionStorage`) and `persistentStore()` (the site's, `localStorage`, whose `secure()` view ciphers at rest), `BrowserClientStorage`s of `framework-commons` under `storageNamespace` (default `""`), read as the bridge is made (both `suspend`). |
| `RemoteScope` | The values of a scope, read by name: `string`, `int`, `long`, `double`, `boolean`, `obj`, `objects`, `strings`; `viewId(name)`/`viewIds(name)` for the nested scopes (`"<name>ViewId"`, `"<name>ViewIds"`). |
| `ViewBinding` | One published view: its values (`scope`), the views it refers to, and who repaints (`onChange`). |
| `DataSecurity` | The session's cipher, with the browser's Web Crypto or, on a page on plain HTTP, the `@noble` packages (`ChannelCrypto`, the same parameters): on each connection an ephemeral ECDH P-256 pair (`startHandshake` → `clientKey`), the host's answer (`completeHandshake(serverKey, sessionId)`), and HKDF-SHA256 to an AES-256-GCM key; a random IV for every value, `Base64(IV ‖ ciphertext and tag)`. `b64Cipher` waits for the current handshake (up to 15 s). |
| `RequestChannel` (internal) | The WebSocket. Each socket starts with the handshake — the client's key, the version, the last request the page saw answered and whether the page is a new one (`newPage`) — and nothing else goes before its answer, which says the last request the host ran: the queue is dropped up to there and the rest goes again. Queued requests are merged into one message, sent one after the other, and each answer clears what it covers and brings the scopes and `releasedViews`. An answer with `pending: true` and a `uri` (it follows a step of the user's) is held, with the ones after it, and the page stays busy; they are drawn together, in order, when one without `pending: true` comes, after `HOLD_MS` (1 s), or when the socket fails or closes. An answer without it is drawn at once: a load that only completes the screen is complementary and makes the host say nothing (ADR 0055). The first message after each handshake — the requests that waited, or a keep-alive when none did — carries what the page keeps (`storage`: the entries of the session store, the persistent one and its secure view, as `session`, `persistent` and `persistent-secure`, each value ciphered with the new connection's key; no field when nothing is kept); the host starts the session with it, and its answer brings the address and the screen. An answer's `storage` (what the host changed) is deciphered with the key of the socket it came on and kept, in order: `null` removes the key, and a value that does not decipher is refused, with a warning in the console. A keep-alive goes out every 15 s (and when the page comes back into view), and the browser's `submitting` flag is set while a user's request waits (after 200 ms, for up to 15 s). |
| `ReconnectController` (internal) | Reconnects after a drop, after a session the host could not make (`1011`), and after a host with its most sessions alive (`4003`), waiting `min(2000·n, 120000)` ms, and shows it in the browser's `error`. The count starts again only when the host answers past the handshake. |
| `ViewGarbageCollector` (internal) | A view the host released, or left out of its `activeViews` after a reconnection, goes at once, or when it leaves the screen. A view that leaves the screen without being released stays: the host is the one authority on which views exist ([ADR 0089](../../../../docs/adr/0089-the-host-says-which-views-exist.md)). |

## Tests

`ClientConformanceTest` (the shared client fixtures of [conformance/client](../conformance/client/), `11-storage.json` among them, embedded at build time by the `generateConformanceFixtures` task, with a fake WebSocket), `ViewBindingTest` (reading a scope, the views it refers to) and `DataSecurityTest` (the ECDH handshake between two sides with the real Web Crypto, the session id in the key, a new IV per value, a changed byte refused; the `@noble` cryptography against Web Crypto both ways, its public key read by Web Crypto, a key off the curve refused), run in a headless Chrome (`./gradlew :framework-cube-remote-bridge:jsTest`).
