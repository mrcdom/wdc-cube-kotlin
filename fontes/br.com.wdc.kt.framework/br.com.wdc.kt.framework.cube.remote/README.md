# Remote Cube

The remote view of Cube MVP: the presenters run on a server, and a client — in a browser, or anywhere that speaks the protocol — paints what they show and sends back what the user does. The protocol and its two ends do not depend on any UI or web technology; the bindings to one are projects of their own.

| Project | Gradle / npm | Platform | What it is |
|---|---|---|---|
| [remote.backend/](remote.backend/) | `framework-cube-remote-backend` | JVM | The host: sessions, one view per scope, dispatch and answer, signed history, the session cipher |
| [remote.backend.javalin/](remote.backend.javalin/) | `framework-cube-remote-backend-javalin` | JVM | The host's routes on Javalin: the WebSocket, the session id each tab asks for, and the client page kept out of caches |
| [remote.bridge.kotlin/](remote.bridge.kotlin/) | `framework-cube-remote-bridge` | Kotlin/JS | The client of the protocol, with no UI technology |
| [remote.bridge.kotlin.react/](remote.bridge.kotlin.react/) | `framework-cube-remote-bridge-react` | Kotlin/JS | React bindings for it (kotlin-wrappers) |
| [remote.bridge.typescript/](remote.bridge.typescript/) | `wdc-cube-kotlin-remote-bridge` | TypeScript | The client of the protocol, with no UI technology |
| [remote.bridge.typescript.react/](remote.bridge.typescript.react/) | `wdc-cube-kotlin-remote-bridge-react` | TypeScript | React bindings for it |

The Kotlin modules are on Maven Central from 0.5.0. The TypeScript packages are on npm, as `wdc-cube-kotlin-remote-bridge` and `wdc-cube-kotlin-remote-bridge-react` from 0.6.0 (`wdc-cube-remote-bridge` and `wdc-cube-remote-bridge-react` up to 0.5.0), with the same version. The WDC Store's TypeScript client imports them from source, through an alias. The WDC Store's remote view uses all of them: its [host application](../../br.com.wdc.kt.store/br.com.wdc.kt.store.view.remote/remote.host/) on the host, and a [TypeScript](../../br.com.wdc.kt.store/br.com.wdc.kt.store.view.remote/remote.views/remote.react.typescript/) and a [Kotlin](../../br.com.wdc.kt.store/br.com.wdc.kt.store.view.remote/remote.views/remote.react.kotlin/) client. The [remote view documentation](../../../docs/architecture-react.md) describes the whole cycle.

**The protocol** is versioned (version 2; the client sends it in the handshake, and a host that does not speak it answers `unsupported-protocol`) and specified message by message in [conformance/](conformance/README.md) — the handshake and what it says of the page (`newPage`), the first message after it, which starts the session and brings what the client keeps for the application (`storage`), the request ids (a request runs once), what a client gets wrong, the close codes (`4001` for a session id the host does not accept, `4002` for a client whose version it does not speak, `4004` for a connection another one took the session from, `1011` for a session the host could not make), how the client shows the address in the browser's history — with **shared fixtures** (`conformance/host/`, `conformance/client/`) that any host or client — in any language — runs to show it speaks it. The Kotlin host, the Kotlin client and the TypeScript client run them in their tests.

`scripts/` holds what the two npm packages share: `copy-license.mjs` (their `prepack`), `verify-npm.mjs` (packs both, installs them outside the repository, compiles and imports them) and `check-published.mjs` (after publishing: asks the registry until both are visible at the new version). The workflow `.github/workflows/publish-npm.yml` runs them.
