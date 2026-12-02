# framework-cube-remote-backend-javalin

The remote Cube backend ([`framework-cube-remote-backend`](../remote.backend/)) on [Javalin](https://javalin.io): the two routes a remote client needs. Another web server gets the same by writing these two pieces over its own API.

Gradle: `implementation("io.github.mrcdom.wdc.kt:framework-cube-remote-backend-javalin:<version>")` (from 0.5.0, not yet published). It brings the host and Javalin 7.

```kotlin
Javalin.create { config ->
    DispatcherController.configure(config, ShopRemoteApplication.REGISTRY) // ws://…/dispatcher/{id}
    IndexHtmlController.configure(config, "kotlin-client")                 // the session cookie on /index.html and /kotlin-client/index.html
}
```

| Class | Responsibility |
|-------|----------------|
| `DispatcherController` | `ws://…/dispatcher/{id}`: checks the session id's HMAC on connect (a socket of an id the host did not sign is closed with `4001`), discards with a line in the log a message that is not one of the protocol's (`RemoteProtocol.malformed`; not JSON included), hands each of the others to the session of the registry with the connection it came on (the session is made on its first handshake: a message before any makes none, and is refused), closes with `4002` a connection another one takes the session from, and releases a session that does not outlive its socket when it closes. A connection that fails or times out is no failure of the session: no alert. It pings each socket every 15 s, and tells the registry how long each message took (`messageHandled`). |
| `IndexHtmlController` | Before `/index.html`, and `/<context>/index.html` of the contexts it is given (clients served under one): plants `app_id` (a new session id signed by the host; `path=/`, ten seconds — the page reads it once) and keeps the page out of caches. |
| `JavalinWebSocketConnection` (internal) | The session's `WebSocketConnection` over Javalin's socket. |

## Tests

`DispatcherControllerTest` (a real server and real sockets: a reconnection keeps its session, the codes `4001` and `4002`, a message before any handshake, what is no message of the protocol, a session that does not outlive its socket) and `IndexHtmlControllerTest` (the cookie on a remote client's page, and on no other). From `fontes/`: `./gradlew :framework-cube-remote-backend-javalin:test`.
