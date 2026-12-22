# framework-cube-remote-backend-javalin

The remote Cube backend ([`framework-cube-remote-backend`](../remote.backend/)) on [Javalin](https://javalin.io): the two routes a remote client needs. Another web server gets the same by writing these two pieces over its own API.

Gradle: `implementation("io.github.mrcdom.wdc.kt:framework-cube-remote-backend-javalin:0.5.0")`. It brings the host and Javalin 7.

```kotlin
Javalin.create { config ->
    DispatcherController.configure(config, registry)                       // ws://…/dispatcher/{id}
    IndexHtmlController.configure(config, "kotlin-client")                 // /index.html and /kotlin-client/index.html out of caches
    SessionInitController.configure(config, registry)                      // GET /api/session/init: a session id for each tab
}
```

| Class | Responsibility |
|-------|----------------|
| `DispatcherController` | `ws://…/dispatcher/{id}`: checks the session id's HMAC on connect, with the registry's `security` (a socket of an id the host did not sign is closed with `4001`), discards with a line in the log a message that is not one of the protocol's (`RemoteProtocol.malformed`; not JSON included), hands each of the others to the session of the registry with the connection it came on (the session is made on its first handshake: a message before any makes none, and is refused), closes with `4004` a connection another one takes the session from, with `4002` a client it refused (`unsupported-protocol`), with `1011` (`session_not_made`) the connection of a session whose first navigation failed, and, when its socket closes, leaves a session that does not outlive it 30 s for its client (`RemoteApplicationSupport.GRACE_AFTER_DROP`), after which the registry's cleanup releases it. A connection that fails or times out is no failure of the session: no alert. It pings each socket every 15 s, and tells the registry how long each message took (`messageHandled`). |
| `IndexHtmlController` | Before `/index.html`, and `/<context>/index.html` of the contexts it is given (clients served under one): keeps the page out of caches. The page carries no session id. |
| `SessionInitController` | `GET /api/session/init`, at the root as the socket: `{"appId": …}`, a new session id signed by the key of the registry it is given, each answer another; `503 {"error":"capacity_exceeded"}` while the registry has its most sessions alive (`isFull`). A tab that holds no id asks here before it opens the socket, so two tabs that load at the same instant never share one ([ADR 0058](../../../../docs/adr/0058-each-tab-asks-for-its-own-session-id.md)). |
| `JavalinWebSocketConnection` (internal) | The session's `WebSocketConnection` over Javalin's socket. |

## Tests

`DispatcherControllerTest` (a real server and real sockets: a reconnection keeps its session, the codes `4001`, `4002`, `4004` and `1011` (the next connection makes the session), a message before any handshake, what is no message of the protocol, a session that does not outlive its socket) `IndexHtmlControllerTest` (a remote client's page out of caches, with no cookie) `SessionInitControllerTest` (tabs that ask at the same instant get a signed id each) and `SessionCapacityControllerTest` (a full host answers `503` and closes with `4003`, until a place is free). From `fontes/`: `./gradlew :framework-cube-remote-backend-javalin:test`.
