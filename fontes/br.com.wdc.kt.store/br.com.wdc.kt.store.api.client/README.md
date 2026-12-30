# store-api-client

Multiplatform HTTP client of the WDC Store's API: runs the server's actions ([`:store-api`](../br.com.wdc.kt.store.api/README.md)) over HTTP.

**Platforms:** JVM, Android, iOS, JS, wasmJs

- `HttpTransport` — the framework's `ActionTransport` (`send(ActionCall): ApiAnswer`): an action goes with its own method and route, with the token the runner puts in the call (`ActionCall.accessToken`), a public one without it; an answer of bytes is asked for with `Accept: application/octet-stream`, and the answer's headers come back with it (the action's `Server-Timing`). `suspend` on every platform (no thread waits for the network). The transport holds no session: the runner renews a token refused as expired, once (`HttpActionRunner`, over `UserSession`).
- `BaseHttpTransport` — what every platform does the same way: the call's token (`Authorization: Bearer`) and the headers: `X-Client-Id` on every call (one per transport) and `X-Request-Id` on each write (a new id per call: the server carries a write out once per id, public or not, so a copy the HTTP client sends by itself is not made twice), and `Prefer: respond-async` when the runner follows the action as a task (`ActionCall.prefersTask`, an action that reports how far it got). Each platform only sends a request (`exchange`): `OkHttpTransport` (JVM and Android, OkHttp's asynchronous call, each call sent once — no retry of its own), `JsHttpTransport` and `WasmHttpTransport` (`fetch`), `IosHttpTransport` (`NSURLSession` data task).
- `StoreApiClient.connect(transport, cryptoProvider, session)` — registers the platform's `CryptoProvider` (the sign-in proof's hashing) and answers the `HttpActionRunner` over the transport and the app's session (each platform passes `{ app.session }`), which carries its token and renews it once when it is refused as expired, which every client entry point gives to its `StoreApplication` (`actions`): the presenters reach the data only through it. The client keeps no session: the sign-in, its renewal and the sign-out are actions of `:store-api`, and the app's session is the presentation's (`UserSession`; [ADR 0046](../../../docs/adr/0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md)).

Used by the local views (Compose and native), where the presenters run on the client. The repositories are not reachable from here: they stay in the server ([ADR 0047](../../../docs/adr/0047-the-repositories-are-not-served-over-http.md)). See the [persistence architecture](../../../docs/architecture-persistence.md).

## Files

```
src/
├── commonMain/kotlin/br/com/wdc/store/api/client/
│   ├── HttpTransport.kt       # The transport of the actions
│   ├── BaseHttpTransport.kt   # Headers, token, the answer; `exchange` per platform
│   ├── HttpSupport.kt         # X-Client-Id, X-Request-Id, new ids
│   └── StoreApiClient.kt      # connect: the ActionRunner over HTTP
├── jvmCommonMain/…/OkHttpTransport.kt    # JVM and Android
├── jsMain/…/JsHttpTransport.kt
├── wasmJsMain/…/WasmHttpTransport.kt
└── iosMain/…/IosHttpTransport.kt
```

The JS and Wasm tests (`BinaryBodyTest`, `FetchCancellationTest`) check that a body of bytes comes through whole and that a cancelled call aborts its `fetch`.
