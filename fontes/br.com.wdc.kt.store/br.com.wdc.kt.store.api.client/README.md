# store-api-client

Multiplatform HTTP client of the WDC Store's API: runs the server's actions ([`:store-api`](../br.com.wdc.kt.store.api/README.md)) over HTTP.

**Platforms:** JVM, Android, iOS, JS, wasmJs

- The platform's HTTP client, the framework's `ApiTransport` (`send(method, path, headers, body): ApiAnswer`): it sends one request with the headers it is told, at `baseUrl` + the path, and gives back the status, the headers (the action's `Server-Timing` among them) and the body. `suspend` on every platform (no thread waits for the network). It knows no session, no token and no header of the API: `SessionTransport`, of `framework-api`, writes them all (the token, `X-Client-Id`, `X-Request-Id`, the language and the zone, `Accept`, `Prefer: respond-async`) and renews a token refused as expired, once. `OkHttpTransport` (JVM and Android, OkHttp's asynchronous call, each call sent once — no retry of its own), `JsHttpTransport` and `WasmHttpTransport` (`fetch`), `IosHttpTransport` (`NSURLSession` data task).
- `StoreApiClient.connect(transport, cryptoProvider, session, locale)` — registers the platform's `CryptoProvider` (the sign-in proof's hashing) and answers the `HttpActionRunner` over a `SessionTransport` of the platform's transport, the app's session (each platform passes `{ app.session }`) and the app's language and zone, which carries the session's token and renews it once when it is refused as expired, which every client entry point gives to its `StoreApplication` (`actions`): the presenters reach the data only through it. The client keeps no session: the sign-in, its renewal and the sign-out are actions of `:store-api`, and the app's session is the presentation's (`UserSession`; [ADR 0046](../../../docs/adr/0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md)).

Used by the local views (Compose and native), where the presenters run on the client. The repositories are not reachable from here: they stay in the server ([ADR 0047](../../../docs/adr/0047-the-repositories-are-not-served-over-http.md)). See the [persistence architecture](../../../docs/architecture-persistence.md).

## Files

```
src/
├── commonMain/kotlin/br/com/wdc/store/api/client/
│   ├── HttpSupport.kt         # The headers of an answer, read from its lines (JS and Wasm)
│   └── StoreApiClient.kt      # connect: the ActionRunner over HTTP
├── jvmCommonMain/…/OkHttpTransport.kt    # JVM and Android
├── jsMain/…/JsHttpTransport.kt
├── wasmJsMain/…/WasmHttpTransport.kt
└── iosMain/…/IosHttpTransport.kt
```

The JS and Wasm tests (`BinaryBodyTest`, `FetchCancellationTest`) check that a body of bytes comes through whole and that a cancelled call aborts its `fetch`.
