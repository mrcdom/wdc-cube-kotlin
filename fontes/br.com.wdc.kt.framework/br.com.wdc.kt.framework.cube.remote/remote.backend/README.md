# framework-cube-remote-backend

The remote backend of Cube MVP: the presenters run on the server, and a client paints the views and talks to them over the remote protocol. The host keeps each view's scope and sends what changed; the client paints it and sends back what the user typed and the events. JVM only, and free of any web server or client technology: the routes on Javalin are [`framework-cube-remote-backend-javalin`](../remote.backend.javalin/), and the clients are the [Kotlin/JS](../remote.bridge.kotlin/) and [TypeScript](../remote.bridge.typescript/) bridges.

It is the Kotlin counterpart of the Java version's `remote.backend`. The WDC Store's remote view is built on it: its `RemoteStoreApplication` is a complete example.

Gradle: `implementation("io.github.mrcdom.wdc.kt:framework-cube-remote-backend:0.5.0")`. It brings `framework-cube` and Gson.

## How an application uses it

Each scope a remote client draws declares the id of the client component that paints it, as in the Java framework; the host reads it by reflection the first time it draws the class, and refuses, per session, a class with another's id or the browser's, or with none:

```kotlin
class OrderScope : Scope() {
    companion object {
        const val CLASS_ID = "4f1c2a9b7e30"   // 12 hex digits by convention; a test that walks the scopes checks them
    }

    var total by field("")
}
```

```kotlin
class ShopRemoteApplication(id: String, security: RemoteAppSecurity) : ShopApplication(), RemoteApplication {

    companion object {
        /** One per host: the ids it hands out, and the addresses of its sessions, are signed with [security]. */
        fun registry(security: RemoteAppSecurity) =
            RemoteApplicationRegistry(security) { id -> ShopRemoteApplication(id, security) }
    }

    override val remote = RemoteApplicationSupport(id, this, content = rootScope, security = security)

    // a signed-in user's session waits for the client to reconnect
    override fun keepsSessionWithoutConnection() = user != null

    override fun updateHistory() = remote.updateHistory()

    // what the application keeps on the client lives in the user's browser
    override fun clientSessionStore() = remote.clientStorage.session()
    override fun clientPersistentStore() = remote.clientStorage.persistent()

    override fun alertUnexpectedError(logger: Log, message: String, e: Throwable) {
        logger.error(message, e)
        remote.browser.alertUnexpectedError(message) // the text only, never the stack trace
    }

    override fun release() {
        remote.release()
        super.release()
    }
}

// in the server (the routes: framework-cube-remote-backend-javalin, or your own over another web server)
val registry = ShopRemoteApplication.registry(RemoteAppSecurity(secret)) // secret: at least 32 bytes, kept by the server
registry.startFlushing()                                 // pushes changes made outside an answer (an action's progress too)
registry.startCleanup(executor)                          // releases the sessions whose client went away
```

## Main classes

| Class | Responsibility |
|-------|----------------|
| `RemoteApplication` | What the application implements: it holds its `remote` support, says whether its session outlives a closed socket, shows unexpected errors and releases itself. |
| `RemoteProtocol` | The version (`VERSION`, `SUPPORTED`), the `unsupported-protocol` answer, what a request id is (`requestIdOf`: a whole number from 0 to `MAX_REQUEST_ID`, 2^53−1; `NEW_PAGE`, the handshake's `-1`) and `malformed(request)`, which says why a message is not one of the protocol's — the transport discards it before the session. |
| `RemoteApplicationSupport` | The work of one session. **Views:** one `RemoteViewImpl` per scope drawn, made the first time a scope that holds it is written, under the `CLASS_ID` its class declares (read by reflection; a class with another's id, or the browser's, is refused per session, and one with none by name). **Protocol:** each client message runs the secret, the sync (`Scope.sync`) and the events (`Scope.dispatch`), and is answered with the scopes of the dirty views, the released views and the signed address — a request that brought an event, even when nothing changed, with its id alone; what an answer that could not be sent carried (the host's key, the released views) goes in the next one. **History:** `safeGo` does not follow an address whose signature is not the host's. **Life:** expiry and `extendLife`; a session whose connection closed expires as one with none, and one that does not outlive its connection is left `GRACE_AFTER_DROP` (30 s, `shortenLife`) once its socket closed — or its whole life, if it came to outlive it meanwhile (a sign-in that ended after the drop). It also holds the browser tab, the session's cipher and what the session keeps in the client's browser (`clientStorage`). **Start:** made from the first message after the handshake (`RemoteDispatcher`), the session goes where the client is with that message, which brings what the client kept (`storage`); the handshake's answer carried only the host's key and version, and the first message's answer always goes, with the address and the screen. |
| `RemoteClientStorage` | What a session keeps in the user's browser ([ADR 0056](../../../../docs/adr/0056-what-the-application-keeps-on-the-client.md)): `session()` (the tab's) and `persistent()` (the site's, with its `secure()` view), the host's copy of them. The client gives them back in the first message after a handshake (`storage`), taken by a session being made; a session the host still has keeps its own copy and sends the client what differs from it, so a change written to a dying socket is not lost; a value that does not decipher with the connection's key is left out. What the application writes is in the copy at once and goes to the client, as a change, in the next message (not in a handshake's answer), each value ciphered with the connection's key, `null` for a removal; a change alone makes the flush write a message, and the changes of a message that could not be built or sent go back, a change made since winning. Nothing bounds what the client sends, beyond the size of a WebSocket message. |
| `RemoteApplicationRegistry` | The live sessions, by id, at most `maxSessions` at once (`UNLIMITED` by default; `isFull`, and `getOrCreate` past it throws `CapacityExceededException`, which the transport closes with 4003): makes one with the factory from the first message after the client's handshake (`getOrCreate`, which `RemoteDispatcher` calls), releases the expired ones (`startCleanup`, `removeExpireds`), and flushes every 50 ms what changed outside an answer, the progress of the events of a message that is running included ([ADR 0074](../../../../docs/adr/0074-what-an-action-changes-while-it-runs-goes-out-before-its-answer.md)) (`startFlushing`). `onCreated` tells of each session made here, and of each one whose client connected to it again (`arrived`), and `releaseIdle(id)` releases one only if it has no socket (its client went on to another instance) — in one step with a socket attaching (`releaseIfIdle`, which the cleanup and the close of a socket use too), so nothing takes a session from under a reconnection; `applications()` is a snapshot of the applications alive, for what the host has to ask of each one (to sign out the ones of a user whose access ended, for example: asked as an action of the application, and what it changes goes out at the next flush); `onMessage` listens to `messageHandled`, which the transport calls after each client message (`RemoteDispatcher` measures each one), for metrics. |
| `RemoteViewImpl` | The remote view of any scope, known by `"<CLASS_ID>:<n>"`. Writing it is drawing it: whole the first time, then a patch of what changed since its last write (`writtenAt`), or nothing; `resend()` makes the next one whole (a new connection, an answer that did not go) and `redraw()` also marks it dirty (what the client sent was not taken). It keeps the views it refers to by field and releases the ones it no longer refers to (in cascade, once no view holds them), and their ids go to the client in `releasedViews`. |
| `RemoteViewHost` | What a view needs from its session (`viewOf`, `markDirty`, …); `RemoteApplicationSupport` is the real one. |
| `BrowserScope`, `RemoteBrowserPresenter` | The client's browser tab, its top view (`7b32e816a191:0`): the alert (`alert(action, code, args…)`: the client turns the code and its arguments into a text; `alertUnexpectedError(message)` sends the code `-1`, a text as it is), the application's root scope (`contentViewId`), start (`-1`), history (`-2`), the alert's OK (`1`), keep-alive (`2`). |
| `RemoteAppSecurity` | The host's signatures: HMAC-SHA256 of the session ids (`newSessionId`, `isSessionId`) and of the navigation addresses (`sign`, `verify`), each in a domain of its own (a prefix in what is signed), so that a signed address — which every client is handed — never makes a session id. One per host, with the key it is given (`RemoteAppSecurity(secret)`, at least 32 bytes; `RemoteAppSecurity.newKey()` makes a random one for a host that alone serves its clients): two hosts in one process sign each with its own. The registry holds it (`security`) and gives it to the routes; each session is given it too. Several instances serving the same clients are given the same secret (the WDC Store's backend derives it from `security.jwt.secret`, `RemoteSigningKey`, so its instances accept each other's ids). Only the server signs and checks: there is no public key. `logName(id)` is how a session id goes to a log: the start of its random part, never the whole id, which is what lets a socket take the session. |
| `RemoteDispatcher` | The protocol between the sockets and the sessions, with no web server ([ADR 0082](../../../../docs/adr/0082-the-hosts-protocol-is-in-its-core-and-a-session-is-made-from-the-first-message.md)): a route hands it each socket (`connected(appId, connection)`), each message (`received`) and each close (`closed`), handing over the same `WebSocketConnection` for each callback of one socket. It checks the session id's signature (`4001` otherwise), agrees each connection's key in its handshake, refuses another version or a message before an accepted handshake (`4002`), a key it cannot read (`4001`), answers the handshake of a session it does not have with its key and version alone and makes the session from the next message (`4003` past `maxSessions`, `1011` when it cannot be made or started), hands the message to the session otherwise, closes with `4004` a connection another one takes the session from, and leaves a session that does not outlive its socket `GRACE_AFTER_DROP` when it closes. A message that is no message of the protocol is discarded with a line in the log. `isDisconnection(error)` tells a failure of the socket itself apart. |
| `RemoteDataSecurity` | A session's cipher for sensitive values (a typed password), on top of TLS: each connection agrees on an AES-256-GCM key by ECDH P-256 (the dispatcher agrees it and hands it to the session; `handshake(clientKey)` does both, and returns the `serverKey`) and HKDF-SHA256 (salt = the session id, info `wdc-cube-remote/aes-256-gcm/v1`); every value carries a random IV of its own, `Base64(IV ‖ ciphertext and tag)`. No long-lived key: forward secrecy. `b64Decipher` answers a value that does not decipher with a `ClientInputException`: the client's mistake, discarded. |
| `WebSocketConnection` | Where a session sends its messages: the web server's socket. The dispatcher hands each message to the session with the connection it came on (`remote.receive(connection, request)`: a message of a connection that is not the one attached is not read), and lets go of it when it closes or another takes its place (`remote.detach(connection)`, which does so only if it is still the one attached). `isOpen` (true unless the implementation says otherwise) tells whether the socket can still carry a message: a session attached to a closed one is held by nothing, and expires. |

## The protocol, in short

- **Client → server**: `{requestId, clientKey?, protocol?, newPage?, ping?, storage?, event: ["<vsid>:<code>", …], "<vsid>": {form data}}`. `storage`, in the first message after a handshake, is what the client keeps, by scope (`session`, `persistent`, `persistent-secure`), each value ciphered; it is read before the form data and the events, which may need it. The form data of a view is synced into its scope before the events run. The handshake carries the `clientKey` and the `protocol` version (`RemoteProtocol.VERSION`, 2); nothing is read before a handshake with a version the host speaks. A `requestId` is a whole number from 0 to 2^53−1. A request runs once: one whose `requestId` is not above the last one run (sent again after a reconnection) is not read; the answer to a handshake carries the last one run, and the handshake of a new page starts the count again — one that says so (`"newPage": true`; with `false` the count is kept even if the page saw no answer, so the requests it sent on a socket that dropped do not run again), or, from a client that does not send the field, one with `-1`.
- **Server → client**: `{requestId, ping?, serverKey?, protocol?, storage?, uri?, pending?, scopes?: [{id, "~"?, …fields, "<name>ViewId", "<name>ViewIds"}], releasedViews?: [vsid, …], activeViews?: [vsid, …]}`. `activeViews` goes once, in the first answer after a handshake on a session that had started, or of a page that is not new: every view the host has, for the client to drop the ones a lost `releasedViews` named (ADR 0070). `storage` is what changed in the client's storage, by scope, each value ciphered, `null` for a removal. A scope the client already has goes as a patch, `"~": true` and only the fields changed since (`null` removes one; ADR 0061). A scope inside a scope goes as the id of its view; a view created while writing goes in the same message. `pending` is `true` while a load off the turn of the actions (a `Delivery`) is on its way (`CubeApplication.deliveriesPending`), and `false` once in the first message after the last one is answered (the application's `deliveriesSettled()` calls `deliveriesSettled()` of its `RemoteApplicationSupport`, which has the next flush send it, with no `scopes` if nothing else changed); the client holds a navigation until then (ADR 0051). A client the host cannot talk to gets `{requestId, error: "unsupported-protocol", protocols: [2]}`.
- **One connection per session.** A connection becomes the session's with its handshake; the transport closes the one it replaces with code `4004`, a socket whose session id the host did not sign, or whose handshake brings a key the host cannot read, with `4001`, a client it cannot talk to (`unsupported-protocol`) with `4002`, and the socket of a session whose first navigation failed with `1011` (the session is released; the client connects again to make it). A session that does not outlive its connection waits `GRACE_AFTER_DROP` (30 s) once its socket closed, and the cleanup releases it past that unless its client came back.
- **What a client gets wrong** is discarded, with a warning in the log and no alert: a message that is not one of the protocol's (`RemoteProtocol.malformed`, which the transport checks before the session), and an event the host cannot take (`ClientInputException`: a code no action handles, a form value that does not convert, a ciphered value that does not decipher). An error of a connection — a client that goes away, a timeout, a frame too large — is no failure of the session: no alert. The answer to every handshake on a session that already started carries every view again; a session's first handshake is answered with its key and version only.

The full specification, and the shared fixtures, are in [conformance/](../conformance/README.md).

The WDC Store's [remote view documentation](../../../../docs/architecture-react.md) describes the whole cycle, with diagrams.

## Tests

`HostConformanceTest` (the shared host fixtures of [conformance/host](../conformance/host/), against the conformance application), `RemoteViewReleaseTest` (views released in cascade), `ExpiredApplicationsTest` (registry and life), `SessionCapacityTest` (the limit to the sessions, asked for at once too), `SessionTakenOverTest` (`onCreated`, `releaseIdle`, `onMessage`), `RemoteProtocolTest` (a message and its answer, the alert, the protocol version, request ids and the new page, what a client gets wrong, a connection and its handshake, an answer that could not be sent), `AnswerNotSentTest` (the released views, and the live views due after a handshake, go in the next answer), `RemoteClientStorageTest` (what the client kept read once per session, the changes sent and put back), `FlushTest` (a busy session does not hold back the others, and no change is lost), `PendingLoadsTest` (a message sent while a load is on its way says `pending: true`, and the flush after it `false`; with no load, nothing), `RemoteAddressTest` (a signed address followed, a forged one not; the derived fields computed before the scopes go out), `RemoteAppSecurityTest` (session ids and addresses signed apart, the key given, the name in a log) and `RemoteDataSecurityTest` (the ECDH handshake with a JCA client, a new key per handshake, a new IV per value, a changed byte or another curve refused, what does not decipher). From `fontes/`: `./gradlew :framework-cube-remote-backend:test`.
