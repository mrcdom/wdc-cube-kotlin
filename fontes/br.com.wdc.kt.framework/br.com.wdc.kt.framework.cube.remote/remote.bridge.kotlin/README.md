# framework-cube-remote-bridge

The client of the remote Cube backend ([`framework-cube-remote-backend`](../remote.backend/)), in Kotlin, compiled to JavaScript by the Kotlin toolchain: the presenters run on the server, and a browser page written in Kotlin paints the scopes they show. It speaks the same protocol as the [TypeScript bridge](../remote.bridge.typescript/) and uses no UI technology: the React bindings are [`framework-cube-remote-bridge-react`](../remote.bridge.kotlin.react/), and any other UI library (Compose HTML, plain DOM) can bind the same way.

Kotlin/JS (browser) only. Gradle: `implementation("io.github.mrcdom.wdc.kt:framework-cube-remote-bridge:<version>")` (from 0.5.0), in a `js { browser() }` source set. It brings `kotlinx-coroutines`.

## How a client uses it

```kotlin
val bridge = RemoteBridge()   // one per page: reads the session cookies the host planted

// a view of any UI library: draw the scope, repaint when it changes, mark it on and off screen
val binding = bridge.bindingOf(vsid)
binding.onChange = { repaint(binding.scope) }
bridge.mounted(vsid)          // … and bridge.unmounted(binding) when it leaves the screen

// what the user does
bridge.setFormField(vsid, "userName", userName)
bridge.setFormField(vsid, "password", password, secret = true)  // ciphered when it goes out
bridge.submit(vsid, 1)

bridge.start()                // the handshake, then the address in the page's hash
```

## Main classes

| Class | Responsibility |
|-------|----------------|
| `RemoteBridge` | One per page. Holds the session id (the `app_id` cookie, kept in `sessionStorage` for reloads), the only cookie the host plants. It also holds the history (the page's hash, signed by the host) and each view's binding (`bindingOf`, `scopeOf`, `mounted`/`unmounted`, `hold`/`release`). Form data goes in with `setFormField`, events with `submit`/`submitSilent`, and `cipher` ciphers a sensitive value. `PROTOCOL_VERSION` goes in the handshake; when the host refuses it, `outdated` turns true, the bridge stops, and the browser's alert shows `outdatedMessage` (default `OUTDATED_MESSAGE`, English; an application may give a translation). It stops the same way, with `takenOverMessage` (default `TAKEN_OVER_MESSAGE`), when the host closes its socket with `4002`: another tab took the session over. |
| `RemoteScope` | The values of a scope, read by name: `string`, `int`, `long`, `double`, `boolean`, `obj`, `objects`, `strings`; `viewId(name)`/`viewIds(name)` for the nested scopes (`"<name>ViewId"`, `"<name>ViewIds"`). |
| `ViewBinding` | One published view: its values (`scope`), the views it refers to, and who repaints (`onChange`). |
| `DataSecurity` | The session's cipher, with the browser's Web Crypto: on each connection an ephemeral ECDH P-256 pair (`startHandshake` → `clientKey`), the host's answer (`completeHandshake(serverKey, sessionId)`), and HKDF-SHA256 to an AES-256-GCM key; a random IV for every value, `Base64(IV ‖ ciphertext and tag)`. `b64Cipher` waits for the current handshake (up to 15 s). |
| `RequestChannel` (internal) | The WebSocket. Queued requests are merged into one message, and each answer clears what it covers and brings the scopes and `releasedViews`. A keep-alive goes out every 15 s, and the browser's `submitting` flag is set while a user's request waits. |
| `ReconnectController` (internal) | Reconnects after a drop, waiting `min(2000·n, 120000)` ms, and shows it in the browser's `error`. |
| `ViewGarbageCollector` (internal) | A view off screen is dropped 4 s later unless held: by a scope that refers to it, or by `hold`. A view the host released goes at once. |

## Tests

`ClientConformanceTest` (the shared client fixtures of [conformance/client](../conformance/client/), embedded at build time, with a fake WebSocket), `ViewBindingTest` (reading a scope, the views it refers to) and `DataSecurityTest` (the ECDH handshake between two sides with the real Web Crypto, the session id in the key, a new IV per value, a changed byte refused), run in a headless Chrome (`./gradlew :framework-cube-remote-bridge:jsTest`).
