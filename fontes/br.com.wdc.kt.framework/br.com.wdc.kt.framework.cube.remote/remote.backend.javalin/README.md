# framework-cube-remote-backend-javalin

The remote Cube backend ([`framework-cube-remote-backend`](../remote.backend/)) on [Javalin](https://javalin.io): the two routes a remote client needs. Another web server gets the same by writing these two pieces over its own API.

Gradle: `implementation("io.github.mrcdom.wdc.kt:framework-cube-remote-backend-javalin:0.5.0")`. It brings the host and Javalin 7.

```kotlin
// one application's module: its registry, its contexts (the folders of deployment/ named remote.*), its routes and start
val module = RemoteHostModule(registry, proxies, *RemoteHostModule.contextPathsUnder(deploymentDir, "remote."))
    .withAllowedOrigins { origin -> origin == "tauri://localhost" }
    .withTlsRequired(true)
Javalin.create { config -> module.configure(config) }
module.start(scheduler, cleanUp)                                          // the registry's flush and expiry, until cleanUp runs
```

Or each controller on its own:

```kotlin
Javalin.create { config ->
    DispatcherController.configure(config, registry, "kotlin-client")    // ws://…/dispatcher/{route}, and under the context
    IndexHtmlController.configure(config, "kotlin-client")                 // /index.html and /kotlin-client/index.html out of caches
    SessionInitController.configure(config, registry, "kotlin-client")   // GET /api/session/init (and under the context): a session id for each tab
    DownloadController.configure(config, registry, "kotlin-client")      // GET …/dispatcher/{route}/download/{download}: the files a session offers
}
```

| Class | Responsibility |
|-------|----------------|
| `RemoteHostModule` | The module of one remote application: `RemoteHostModule(registry, proxies = TrustedProxies.NONE, vararg contextPaths)`, with `withAllowedOrigins(allowed)` and `withTlsRequired(required)` (both off by default, as `UpgradePolicy` says; the module holds its policy, which the dispatcher's route reads at each upgrade, so either counts after `configure` too), `configure(config)` (the four controllers below, at the root and under each context path), `start(scheduler, cleanUp)` (`registry.init`), and `security` and `registry`. `contextPathsUnder(deploymentDir, prefix)` gives the names of the folders of `deploymentDir` that start with `prefix` (`"remote."` for the remote shells), none when the folder is missing or cannot be read, which is logged ([ADR 0187](../../../../docs/adr/0187-the-remote-host-is-a-module-and-finds-its-contexts.md)). |
| `DispatcherController` | `ws://…/dispatcher/{route}`, and `/<context>/dispatcher/{route}` of the contexts it is given (the route is the session id's part before the dot; the whole id comes in the handshake), on Javalin: hands each socket, each message and each close to the core's `RemoteDispatcher`, which holds the protocol — the session id's check, the handshake, the session made from the first message after it, the close codes (`4001`, `4002`, `4003`, `4004`, `1011`, `1008`), the 10 s a socket has to send its handshake, and the wait for a client whose socket closed ([ADR 0082](../../../../docs/adr/0082-the-hosts-protocol-is-in-its-core-and-a-session-is-made-from-the-first-message.md)). What is Javalin's stays here: the route, the checks before the upgrade (`UpgradePolicy`, below), a ping of each socket every 15 s, one `JavalinWebSocketConnection` per socket, handed over for each of its callbacks, and the log of a socket's error (a failure of the socket itself, `RemoteDispatcher.isDisconnection`, is no failure of the session: no alert). |
| `DownloadController` | `GET /dispatcher/{route}/download/{download}`, at the root and under each context it is given: the file a session offers, at an address signed for that session and valid one hour (404 otherwise), with `Content-Disposition` (`attachment` or `inline`, the name in ASCII and in UTF-8), `X-Content-Type-Options: nosniff`, `Content-Security-Policy: sandbox; default-src 'none'` and no-cache. Its path sits under the session's socket, so the routing that sends the socket to its instance sends the file there too ([ADR 0135](../../../../docs/adr/0135-files-go-over-the-remote-channel.md)). The socket's binary frames (a file the client sends) go to the dispatcher (`receivedBinary`). |
| `IndexHtmlController` | Before `/index.html`, and `/<context>/index.html` of the contexts it is given (clients served under one): keeps the page out of caches. The page carries no session id. |
| `SessionInitController` | `GET /api/session/init`, at the root as the socket and under each context it is given: `{"appId": …}`, a new session id signed by the key of the registry it is given, each answer another; `503 {"error":"capacity_exceeded"}` while the registry has its most sessions alive (`isFull`); `429 {"error":"too_many_requests"}` with `Retry-After` past the client address's share a minute (`RemoteApplicationRegistry.sessionInitsPerMinute`; the address resolved with the `trustedProxies` it is given). A tab that holds no id asks here before it opens the socket, so two tabs that load at the same instant never share one ([ADR 0058](../../../../docs/adr/0058-each-tab-asks-for-its-own-session-id.md)). |
| `UpgradePolicy` (internal) | Before each socket's upgrade, `403` and no socket: an `Origin` that names neither the request's own host (same host and port) nor one it allows (`allowOrigins`, given by `RemoteHostModule.withAllowedOrigins` or the `allowedOrigins` of `DispatcherController.configure`) (`origin_not_allowed`; a request without `Origin`, from a desktop or mobile client, passes); and, with `requireTls` (`withTlsRequired`), a request that came neither with an `https` scheme nor with `X-Forwarded-Proto: https` from a trusted proxy (`tls_required`; a loopback client always passes) Both are read at each upgrade ([ADR 0147](../../../../docs/adr/0147-a-socket-proves-its-session-in-the-handshake-and-the-host-guards-the-upgrade.md), [ADR 0187](../../../../docs/adr/0187-the-remote-host-is-a-module-and-finds-its-contexts.md)). |
| `JavalinWebSocketConnection` (internal) | The session's `WebSocketConnection` over Javalin's socket. Its `clientIp` is read once, as the socket opens: `X-Real-IP` when the socket comes from one of the `trustedProxies` given to `DispatcherController.configure` (the proxy overwrites it), else the socket's address — never the first item of `X-Forwarded-For`, which the client chooses ([ADR 0083](../../../../docs/adr/0083-details-of-the-remote-host-and-clients.md)). |

## Tests

`DispatcherControllerTest` (a real server and real sockets: a reconnection keeps its session, the codes `4001`, `4002`, `4004` and `1011` (the next connection makes the session), a message before any handshake, a session made only from the message after the handshake, what is no message of the protocol, a session that does not outlive its socket) `IndexHtmlControllerTest` (a remote client's page out of caches, with no cookie) `SessionInitControllerTest` (tabs that ask at the same instant get a signed id each) `SessionCapacityControllerTest` (a full host answers `503` and closes with `4003`, until a place is free) and `SocketPolicyTest` (another site's `Origin` and a socket not over TLS get `403`, an address past its share of session ids gets `429`). From `fontes/`: `./gradlew :framework-cube-remote-backend-javalin:test`.
