# Remote View Protocol — Host and Client over WebSocket

> **What this is:** the wire contract between a remote Cube **host** (the presenters run on the server) and its **clients** (a browser page draws the scopes and sends the user's events back), version **3**. It is written for engineers who implement a host or a client. Every statement here describes the code of this repository; where this document and the code disagree, the code is right, and this document must be corrected.
>
> **Where else to look:** the [conformance fixtures](../fontes/br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube.remote/conformance/README.md) check the same rules message by message, and every host and client of this repository runs them (§17). [architecture-react.md](architecture-react.md) explains how the remote view fits the WDC Store, and [security-architecture.md](security-architecture.md) covers authentication. The decisions are in [docs/adr/](adr/README.md).
>
> **Paths:** unless a path says otherwise, the files named here are under `fontes/br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube.remote/`: the host in `remote.backend` (no web server) and `remote.backend.javalin` (its routes on Javalin), the clients in `remote.bridge.typescript` and `remote.bridge.kotlin` (Kotlin/JS).

## Contents

1. [Roles](#1-roles)
2. [Terms and identifiers](#2-terms-and-identifiers)
3. [The session id (`appId`)](#3-the-session-id-appid)
4. [The host's signing key](#4-the-hosts-signing-key)
5. [Getting a session id: `GET /api/session/init`](#5-getting-a-session-id-get-apisessioninit)
6. [The handshake and the connection key](#6-the-handshake-and-the-connection-key)
7. [The WebSocket: endpoint and lifecycle](#7-the-websocket-endpoint-and-lifecycle)
8. [Messages from the client](#8-messages-from-the-client)
9. [Messages from the host](#9-messages-from-the-host)
10. [Event codes, alerts and close codes](#10-event-codes-alerts-and-close-codes)
11. [How a scope is written](#11-how-a-scope-is-written)
12. [Who decides which views exist](#12-who-decides-which-views-exist)
13. [Navigation and signed addresses](#13-navigation-and-signed-addresses)
14. [What the page keeps: client storage](#14-what-the-page-keeps-client-storage)
15. [Reload and reconnection](#15-reload-and-reconnection)
16. [Keep-alive, life, capacity and timers](#16-keep-alive-life-capacity-and-timers)
17. [Implementing a host or a client](#17-implementing-a-host-or-a-client)
18. [Constants](#18-constants)

---

## 1. Roles

| Role | What it does | In this repository |
|---|---|---|
| **Host** | Holds the presenters and their scopes, runs the client's events, navigates, writes the scopes that changed, and is the only authority on which views exist. | `RemoteDispatcher` (the protocol, with no web server), `RemoteApplicationRegistry` (the sessions), `RemoteApplicationSupport` (one session's work), `RemoteViewImpl` (one view per scope), `BrowserScope` and `RemoteBrowserPresenter` (the page's top view). On Javalin: `DispatcherController`, `SessionInitController`, `IndexHtmlController`. |
| **Client (bridge)** | Gets a session id, makes the handshake, keeps one binding per view, sends what the user typed and the events, keeps the page's storage, reconnects after a drop. It holds no business or navigation rule: it asks, and the host decides. | The TypeScript bridge (`ScopeCoordinator`, `FlushRequestContext`, `DataSecurity`, `ReconnectController`, `ViewGarbageCollector`) and the Kotlin/JS bridge (`RemoteBridge`, `RequestChannel`, `DataSecurity`, `ReconnectController`, `ViewGarbageCollector`). Both are browser clients and speak the same protocol. |
| **View technology** | Draws each view from its binding and tells the bridge when a view enters and leaves the screen. It does not speak the protocol. | The React bindings of each bridge (`remote.bridge.typescript.react`, `remote.bridge.kotlin.react`), and the WDC Store's two React clients built on them. |

The protocol is the framework's, for any Cube application ([ADR 0010](adr/0010-server-driven-remote-views.md)); one wire serves every host and client ([ADR 0063](adr/0063-one-wire-for-every-host-and-client.md)).

**Invariants:**

- Everything a client draws is a scope, known by the id of the view that draws it (the vsid). The host sends only the views that changed, each one whole or as a patch (§11).
- The client never makes a vsid: it learns each one from the host.
- The browser view, vsid `7b32e816a191:0`, is the page's top view: the application's root scope is its `content`, and the start, the history, the alert and the keep-alive go through its events (§10).

```mermaid
sequenceDiagram
    participant Client
    participant Host

    Client->>Host: GET /api/session/init (a tab that holds no id)
    Host-->>Client: {"appId": "<random>.<signature>"}
    Client->>Host: WebSocket /dispatcher/{route}
    Client->>Host: handshake {requestId, newPage, path, clientKey, protocol: 3, appId}
    Host-->>Client: {requestId, serverKey, protocol: 3}
    Note over Client,Host: both derive the connection key
    Client->>Host: first message: the requests that waited (or a keep-alive), with storage
    Host->>Host: makes the session from it, goes where the page is
    Host-->>Client: {requestId, uri, scopes: [browser view, root scope, …]}
    Client->>Host: {requestId, event: ["<vsid>:<code>"], "<vsid>": {form data}}
    Host-->>Client: {requestId, uri?, scopes: [the views that changed], releasedViews?}
```

---

## 2. Terms and identifiers

| Term | Meaning |
|---|---|
| **`appId`** | The session id, `<random>.<signature>` (§3). It goes in the handshake (§6.1), never in an address. |
| **route** | The `<random>` part of the `appId`, alone. It goes in the socket's path, `/dispatcher/{route}`, and in a download's address, so that a proxy can take a session's requests to its instance. It opens nothing: without the signature it is no session id. |
| **vsid** | The id of a view instance, `<classId>:<n>` (`7eb485e5f843:3`). |
| **classId** | The id of the client component that draws a kind of scope: the `CLASS_ID` its scope class declares (a `const val` of its companion; 12 hex digits in this repository). The host reads it by reflection the first time it draws the class ([ADR 0077](adr/0077-each-scope-declares-the-id-of-its-client-component.md)). |
| **instance number** | `0` for the browser view; every other view of a session gets the next number of a per-session counter that starts at `1`. |
| **browser view** | The page's top view: classId `7b32e816a191`, vsid `7b32e816a191:0`. |
| **connection key** | The AES-256 key one socket agrees on in its handshake (§6). |
| **form data** | What the user typed, sent under a view's vsid. An event's arguments are named `p.<name>` (`p.path`, `p.quantity`, `p.password`); a field of the scope's form goes under the field's own name (`street`). |
| **`"#"`** | The first field of every scope on the wire: its vsid. |
| **`"~"`** | `"~": true`, right after `"#"`, marks a scope as a patch (§11.2). |

**An event item** is `"<vsid>:<eventCode>"`. The vsid contains a `:`, so the host splits on the **last** `:`: `"7b32e816a191:0:-1"` is vsid `7b32e816a191:0`, code `-1`.

---

## 3. The session id (`appId`)

The id carries its own signature, so the host can tell an id it made without any storage (`RemoteAppSecurity`).

```
part1 = Base62( 32 random bytes from SecureRandom )
part2 = sign("session-id", part1)
appId = part1 + "." + part2

sign(purpose, text) = Base62( first 16 bytes of HMAC-SHA256( signingKey, UTF-8(purpose + "\n" + text) ) )
```

The purpose keeps one kind of signature from passing for another: an address the host signed (§13, purpose `address`) is never a valid session id ([ADR 0083](adr/0083-details-of-the-remote-host-and-clients.md)).

**Check, on the handshake:** the handshake's `appId` must be non-blank, split on `.` into exactly two parts, the first non-empty, the second equal to `sign("session-id", part1)`, compared in constant time, and the first the route of the socket's path (§7.1). Otherwise the host closes the socket with `4001` (`reload_required`) before it reaches any session: a socket with a forged id cannot replace the connection of a real one.

`part2` is the secret: it travels only inside the handshake, the first message of a connection, and never in a URL, where proxies, access logs and monitoring would record it. The route, `part1`, is in the URL; it finds a session, and opens none.

In logs the host writes only the first 8 characters of the random part (`RemoteAppSecurity.logName`): the whole id is what lets a socket take a session.

---

## 4. The host's signing key

The host has one secret: the **signing key** of `RemoteAppSecurity(secret)`, at least 32 bytes, with which it signs session ids (§3) and addresses (§13). The application gives it; there is no default key ([ADR 0069](adr/0069-a-remote-host-signs-with-the-key-it-is-given.md)). `RemoteAppSecurity.newKey()` makes a random one, for a host whose sessions may end with its process. The registry and every session it makes must use the same `RemoteAppSecurity`: the registry refuses an application that signs with another.

The host keeps **no** long-lived cipher key: each socket agrees on its own (§6).

**The WDC Store** derives its signing key from its JWT secret (`RemoteSigningKey`, in `:backend`): HMAC-SHA256 of the label `wdc-store/remote-session-ids/v1` under `security.jwt.secret`. A restart, and every instance with the same secret, accepts the ids and addresses signed before; changing the secret changes the key. See [running-several-instances.md](running-several-instances.md).

---

## 5. Getting a session id: `GET /api/session/init`

A browser tab that holds no session id asks the host for its own before it opens the socket ([ADR 0058](adr/0058-each-tab-asks-for-its-own-session-id.md)). Each answer is a new id, so two tabs that load at the same instant never share one. The page itself carries no id.

```
GET /api/session/init            (and GET /<context>/api/session/init, for each context the host is configured with)
```

`SessionInitController` answers:

- **`200`**, `Content-Type: application/json`, body `{"appId": "<appId>"}`.
- **`503`**, body `{"error":"capacity_exceeded"}`, while the registry has its most sessions alive (§16.3).
- **`429`**, body `{"error":"too_many_requests"}` and `Retry-After` in seconds, when the client's address asked for more than its share in the current minute (§16.3).

Both carry `Cache-Control: no-cache, no-store`, `Pragma: no-cache` and `Expires` at the epoch (a date header set to 0). `IndexHtmlController` sends the same headers for `/index.html` and `/<context>/index.html`. The call needs no cookie and no authentication header.

**Both bridges** ask at the root path (`/api/session/init`), with `cache: 'no-store'` and a timeout of 10 s per attempt. A failed attempt (no answer, an HTTP error, no `appId` in the body) is logged in the console, and the bridge asks again after a wait that starts at 1 s and doubles up to 30 s. The bridge keeps the id in the tab's `sessionStorage` (key `app_id`, §15.1) and opens no socket before it has one.

---

## 6. The handshake and the connection key

Every socket — the first one and each reconnection — starts with a handshake that agrees on a key of its own, by ephemeral ECDH. No long-lived cipher key exists on either side, so a recorded connection cannot be deciphered later ([ADR 0011](adr/0011-remote-channel-security.md)).

### 6.1 The messages

1. **Client → host**, the first message on the socket:

   ```json
   { "requestId": -1, "newPage": true, "path": "/",
     "clientKey": "<Base64 of the X.509 SubjectPublicKeyInfo of an ephemeral P-256 public key>",
     "protocol": 3, "appId": "<appId>" }
   ```

   - `requestId`: the last request the client saw answered, `-1` when none.
   - `newPage`: `true` until one of the page's handshakes is answered, `false` from then on (§15.3) ([ADR 0032](adr/0032-a-page-says-whether-it-is-new.md)). The field is optional for a host: without it, a handshake with `requestId` `-1` is taken for a new page, and any other is not.
   - `path`: the address the page is at (its hash, without `#`; `/` when the hash is empty).
   - `appId`: the session's id (§3), which the socket's path names only by its route.
   - A message with a non-blank `clientKey` is a handshake.

2. **Host → client**, the answer:

   ```json
   { "requestId": -1, "serverKey": "<Base64 SubjectPublicKeyInfo of the host's ephemeral P-256 public key>", "protocol": 3 }
   ```

   - `requestId`: for a session the host has, the higher of the handshake's own id and the last request it ran; to a new page, `-1` (its count starts again, §15.3). For a session the host does not have yet, `-1` to a new page and the handshake's own `requestId` to any other.
   - To a session the host does not have yet, the answer carries only `requestId`, `serverKey` and `protocol`: the session is made from the next message (§7.2) ([ADR 0082](adr/0082-the-hosts-protocol-is-in-its-core-and-a-session-is-made-from-the-first-message.md)).
   - To a session that already started (a reconnection, a reload), the answer also carries the address (`uri`), every view whole (`scopes`) and `activeViews` (§15.3).
   - It never carries `storage`: the host's changes go in the next message (§14).

3. **The client's first message after the answer** goes at once: the requests that waited, or a keep-alive when none did, with the page's `storage` (§14). Nothing but the handshake goes out on a socket before its answer: not a request, not a keep-alive ([ADR 0105](adr/0105-the-bridges-take-and-send-messages-through-two-queues.md)).

**The client checks the answer.** The first message on a socket must have `"protocol": 3`, a string `serverKey` and a numeric `requestId`. One that does not comes from no host the client can talk to: the client closes that socket, sends nothing on it, and connects again as after a drop (§15.4). A message `{"error": "unsupported-protocol", …}` is the version's refusal (below), and is handled as such wherever it comes.

**The version's refusal.** A handshake whose `protocol` is not a version the host speaks (or is missing, or is not a whole number), and any message on a socket whose handshake was not accepted, are answered with

```json
{ "requestId": -1, "error": "unsupported-protocol", "protocols": [3] }
```

(`requestId` is the message's own) and the host closes the socket with `4002` (`unsupported_protocol`). Nothing in the message is read, and no session is made from it. The client stops: it sends nothing more, does not reconnect, and tells the user the page is out of date (§10.2) ([ADR 0016](adr/0016-versioned-remote-protocol.md)). The version goes up only when the wire changes in a way the other side cannot read: version 2 came with the patches (§11.2), which a version 1 client would read as whole scopes and lose the fields they leave out ([ADR 0061](adr/0061-a-scope-goes-as-a-patch-of-what-changed.md)); version 3, with the `appId` in the handshake and only its route in the path: a version 2 client names its session in the path alone, with its dot; that path is no route, so the host closes the socket with `4001`, and the client reloads, and is told it is out of date only after a second `4001` ([ADR 0147](adr/0147-a-socket-proves-its-session-in-the-handshake-and-the-host-guards-the-upgrade.md)).

**A key the host cannot read.** A handshake whose `clientKey` is not the Base64 SubjectPublicKeyInfo of a P-256 public key is not answered: the host stops ciphering with the key of the connection before (unless a newer connection took the session over meanwhile) and closes the socket with `4001`.

**An id the host cannot take.** A handshake whose `appId` is missing, forged or of another route is not answered either: the host closes the socket with `4001`, and the socket never reaches a session. A second handshake on the same connection naming another `appId` is closed the same way.

### 6.2 The key

Both ends compute the same 32 bytes (`RemoteDataSecurity.Agreement` on the host, `ChannelCrypto` in the clients):

```
shared = ECDH-P256( own private key, peer's public key )   -- the 32-byte x-coordinate
key    = HKDF-SHA256( ikm  = shared,
                      salt = UTF-8(appId),                 -- the whole id, both parts and the dot
                      info = UTF-8("wdc-cube-remote/aes-256-gcm/v1"),
                      length = 32 )
```

HKDF is that of RFC 5869 (extract, then one block of expansion). The key is an AES-256 key for the rest of the socket; a reconnection agrees on a new one.

### 6.3 Ciphered values

What travels ciphered: every storage value, in both directions (§14), and each form value a scope declares ciphered (`FormParam.ciphered("p.password")`, §8).

- AES-256-GCM, 128-bit tag, no additional data.
- **Each value has its own random 12-byte IV**, sent in front of it.
- On the wire: `Base64( IV(12) ‖ ciphertext ‖ tag(16) )`, standard Base64 with padding.
- A value that does not authenticate (changed, or ciphered with another socket's key) is refused.

A client ciphers a secret form value when its request goes out, with the key of the socket it goes on: a value sent again after a reconnection (its request went before the drop and saw no answer) is ciphered with the new socket's key; one typed while the socket is down is not kept (§15.4). In both bridges, ciphering waits up to 15 s for a handshake to complete, and then fails.

### 6.4 Pages on plain HTTP

Browsers give Web Crypto only to secure contexts (HTTPS, or `localhost`). Without it, both bridges use a pure JavaScript implementation (the `@noble` packages) with the same parameters, and the host cannot tell the two apart ([ADR 0075](adr/0075-a-page-on-plain-http-ciphers-with-pure-javascript.md)). Over plain HTTP this keeps the values from whoever only listens on the network; it does not keep them from whoever can change the traffic (who can change the page's script), and nothing authenticates the host's key: TLS does. A browser that cannot make the key pair at all stops before it sends a handshake, and tells the user the page needs a secure connection (§10.2).

### 6.5 What the key protects, and what TLS must

The ECDH exchange is not authenticated: neither end proves who it is while agreeing on the key. It protects against a **passive** observer (one who records the traffic, now or to read it later), but not against an **active** attacker between the two, who could agree on a key with each side. Against that, the channel relies on TLS (`wss://`), which authenticates the host. In production the host is served over HTTPS only, and it can refuse every upgrade that did not arrive over TLS (§7.1, `requireTls`).

---

## 7. The WebSocket: endpoint and lifecycle

### 7.1 Endpoint

```
ws(s)://<host>/dispatcher/{route}        (and /<context>/dispatcher/{route}, for each context the host is configured with)
```

- The bridges choose `wss://` unless the page was loaded over `http:`, and open the socket at the root path.
- `route` is the first part of the `appId` (§3): Base62, at most 64 characters; a path with anything else is closed with `4001`. The whole `appId` travels only in the handshake (§6.1): no header, no cookie.
- **Before the upgrade** the host checks the request (`UpgradePolicy`, in `remote.backend.javalin`) and refuses it with HTTP `403`, opening no socket:
  - an `Origin` header that names neither the request's own host (same host and port) nor an origin the application allows (`DispatcherController.configure(allowedOrigins = …)`; the WDC Store passes its CORS settings): a page of another site cannot open a session's socket in the user's browser. A request without `Origin` (a desktop or mobile client) passes;
  - with `requireTls` on (`DispatcherController.configure(requireTls = true)`; the WDC Store reads `server.requireTls`), a request that did not arrive over TLS: neither an `https` scheme nor `X-Forwarded-Proto: https` from a trusted proxy. A client on the loopback address always passes, for local development (§6.5).
- The bridges ask for the subprotocol `wdc`; nothing on the host reads it.
- Every message, in both directions, is one JSON text frame holding one JSON object.

The WDC Store's backend registers the route at the root and under each folder of `deployment/` whose name starts with `remote.` (`RemoteHostModule.contextPathsUnder`), such as `remote.react.kotlin`, the context of its Kotlin/JS client (`RemoteHostBootstrap`).

### 7.2 The host

`RemoteDispatcher` knows no web server: a route hands it each socket (`connected`), each message (`received`) and each close (`closed`), as a `WebSocketConnection` (`sendText`, `close(code, reason)`, `isOpen`, `clientIp`). `DispatcherController` does it on Javalin, with one connection object per socket, and turns on Javalin's automatic pings every 15 s. The client's address (`clientIp`) is the `X-Real-IP` header only when the socket comes from a trusted proxy, otherwise the socket's peer ([ADR 0091](adr/0091-the-client-address-comes-from-a-trusted-proxy.md)).

The dispatcher keeps one endpoint per route: the session id, the current connection, the key it agreed on (none until its handshake), its handshake, and whether the first message after that handshake is still to come.

**A socket connects.**

1. The path is checked to be a route (§7.1); anything else is closed with `4001`.
2. The socket waits for its handshake, and belongs to no session meanwhile: one that sends none in **10 s** is closed with `1008` (`handshake_timeout`), and nothing of it is kept. A message before the handshake is refused (§6.1): it is answered with `unsupported-protocol`, the socket is closed with `4002`, and it takes nothing.

**The handshake comes.**

1. Its `appId` is checked (§3): non-blank, signed by the host, its route the path's. Otherwise the socket is closed with `4001`.
2. The socket takes the session's endpoint over, in one step with finding it: it becomes the current connection, with no key yet.
3. The connection it replaced, if any, is detached from the session and closed with `4004` (`session_replaced`): a page still open on it stops and tells its user (§10.3) ([ADR 0028](adr/0028-one-page-per-remote-session.md)).

**A message comes.**

- A message from a connection that is no longer the current one is ignored.
- A message that is not one of the protocol's (§8.2) is discarded with one warning in the log.
- A **handshake** is checked (§6.1). If the session exists, it is reattached to this connection with the new key and set up for a reconnection (§15.3), and the answer carries the screen; if the session does not exist (or was being let go of at that moment), the answer carries only the key and the version. The handshake takes effect only while its connection is still the current one, asked again once it holds the session's message lock, which the newer connection's handshake waits for too: the handshake of a replaced connection never puts its key or its socket in place of a newer one's, and gets no answer. It waits for that lock holding none of the connection's: a write of the session that fails on the socket a takeover just closed may be told the close on the writing thread, and the close needs the connection's.
- **Any other message** on a connection without an accepted handshake is refused (§6.1). Otherwise it goes to the session, which extends its life (§16.2).
- **A session is made from the first message after its handshake** (`RemoteApplicationRegistry.getOrCreate`), when the host has none of that id. It takes the page's `storage` from that message, then goes to the browser view's `p.path` in it (the page's start), or else to the handshake's `path`; only an address the host signed is followed (§13). That message is **answered, not carried out**: what the user typed and the events in it were aimed at a session that no longer exists, and the navigation that made the session took their place. The answer carries the message's `requestId`, as a request carried out, with the address and the screen, even when nothing changed.
- **A session that cannot be made** — its application cannot be created, or its first navigation fails — is let go of, and the socket is closed with `1011` (`session_not_made`); the page connects again with the same id, and the message after its next handshake makes the session again ([ADR 0060](adr/0060-a-session-that-could-not-be-made-closes-with-1011.md)).
- **A host at its session limit**, or a client address at its share of the sessions, closes, with `4003` (`capacity_exceeded`), a socket whose first message after the handshake would make a session; that message gets no answer (§16.3).
- A connection does not become the session's by a message: only its handshake attaches it. A message of a replaced connection, still being handled when the reconnection's handshake comes, cannot put the dead connection back in place of the live one.

**Messages of one session are handled one at a time.** A message and its answer hold the session's message lock; no handshake, session start or other message of the session comes between. Only the flush passes, to show what the events of the message change while they run (§9.1).

**What the client gets wrong is discarded, not failed on** ([ADR 0026](adr/0026-what-a-remote-client-gets-wrong-is-discarded.md)). The host writes a warning in its log, shows the user no alert, and the session goes on. This covers the malformed messages of §8.2, an event item that is not `"<vsid>:<integer>"`, form data that is not an object, an event code the scope does not declare or no presenter bound, a form value that does not convert, a name in a view's form data that is neither a field of its form nor a value one of its events reads, and a ciphered value that does not decipher. For a form value or an event the view could not take, the host sends the view whole again, as it has it. An error alert is left for what fails on the host (§10.2).

**A socket closes.** If the closing connection is not the current one (a newer one replaced it: the reload or reconnection case), the close is ignored. Otherwise the endpoint is removed, in one step with the check, and the session lets go of this connection only (one a reconnection attached meanwhile stays). A session that does not outlive its connection then gets at most 30 s more to wait for its client (§16.2).

**Releasing a session.** A session is released only when no open connection holds it, in one step with a connection attaching (`claimIfIdle`): the expiry sweep, a close and a notice that the client moved to another instance never take a session from under a reconnection, and a reconnection never attaches to a session being released. A connection that comes while a session is being released finds none, and the session is made anew.

**A socket error** never alerts the session's user: nothing failed in the session. `DispatcherController` logs an input/output failure (`IOException`: a closed channel, a broken pipe, a reset) at debug level, and any other error (a frame the client got wrong, the idle timeout) as a warning.

### 7.3 The client

Phases of a page:

1. **Session id** — from the tab's `sessionStorage`, or from `/api/session/init` (§5).
2. **Connecting** — opens the socket.
3. **Handshake** — makes a key pair, sends the handshake, waits for the answer, derives the key. Requests made meanwhile wait in the queue.
4. **Connected** — sends its first message at once (§6.1), then each request as the user acts, merged with whatever else waits.
5. **Reconnecting** — after a drop, waits and connects again (§15.4).
6. **Stopped** — after `4002`, `4004`, `unsupported-protocol`, a second `4001` before any handshake was answered, or a key pair the browser cannot make: nothing more goes out, no reconnection, and the browser view's alert says why (§10.2).

Both bridges keep two queues ([ADR 0105](adr/0105-the-bridges-take-and-send-messages-through-two-queues.md)): incoming messages are handled one at a time, in order (the handshake's answer included); outgoing flushes go one at a time, in order. A request is dropped from the queue when the answer that covers it is drawn (the handshake's answer drops what it covers as it is handled). A flush sends only if its socket is still the current one, open and past its handshake; otherwise its requests stay queued for the next handshake. A client acts on a close code only when it comes on its current socket.

---

## 8. Messages from the client

### 8.1 Fields

Every message is one JSON object. The fields:

| Field | Type | When | Meaning |
|---|---|---|---|
| `requestId` | whole number, `0` to 2^53−1 (`-1` only in a handshake) | always | The request's id, growing. A page numbers its requests from `0` when it loads. The host runs a request once: a message whose `requestId` is not above the last one it ran (§15.3) is not run, and gets no answer of its own. |
| `protocol`, `appId`, `clientKey`, `path`, `newPage` | number, string, string, string, boolean | handshake only | §6.1. |
| `event` | array of strings | requests | Items `"<vsid>:<eventCode>"`. The same item more than once in a message runs once. Items run in the order they first appear. |
| `"<vsid>"` | object | requests | That view's form data: the values its events read, and the fields of its form that go with the next event, which the host takes into the scope before the events of the same message run (`Scope.sync`). Form data for a vsid the host does not know is ignored. |
| `storage` | object | the first message after each handshake, when the page keeps anything | What the page keeps, by scope (§14). Never in the handshake. |
| `locale` | object | the first message after each handshake, and the next one after it changes; optional | The client's language and time zone: `{"language": "pt-BR", "timeZone": "America/Sao_Paulo"}`, a BCP 47 tag and an IANA zone or an offset (`-03:00`). A value the client does not know is left out, and so is the field when it knows neither. The host gives them to the application before anything else in the message runs; a value told alone changes that one. They are the client's input, for what it is shown, never for what it may do. Never in the handshake. |

**Form data.** Event arguments go under `p.<name>`, as the event declares them (`eventOf(2, FormParam.asInt("p.quantity"))`). A form value the scope declares ciphered (`FormParam.ciphered("p.password")`) is ciphered by the client (§6.3), and the host deciphers it as the event's argument (`CubeApplication.decipherClientValue`): it is never kept in a scope. In the WDC Store, the login's password is the only one. The clients set such a value with `setSecretFormField`.

**The fields of a form** ([ADR 0152](adr/0152-a-form-field-is-one-declaration-of-the-scope.md)). A field the scope declares with `field(FormParam.asString("street"), "")` goes in its view's form data under its own name, with the page's next request, of any of its views (the browser's keep-alive included, which then carries it and has it taken): the host takes it, as the user typed it, before it runs the events of that message, and draws nothing of it (the client shows it already). A field declared with `liveField(5, …)` goes at once, as a silent event of its own (code `5`, §16.4) with the value under the field's name. What the presenter writes back that differs from what was typed goes out as any change, and a value equal to it does not. A view's form data is taken whole or not at all: a name that is neither a field of the view's form nor a value one of its events reads, or a value that does not convert, is the client's mistake (§7.2), none of it is taken, and none of that view's events in the same message runs (they would read the values from before); the other views of the message go on. A secret is never a field: it goes as the value of the event that uses it. Each client's writer keeps its own copy of the view's scope with the value it sends ([ADR 0153](adr/0153-a-fields-writer-keeps-the-views-state-of-the-field.md)), so the view shows what was typed. The host has it once it arrives: a live field after its round trip, a kept field with the next request.

**Merged requests.** A bridge merges every request that waits into one message: the `event` arrays are concatenated, the form data of each vsid is merged, and `requestId` is the last request's.

### 8.2 What the host discards unread

A message is no message of the protocol (`RemoteProtocol.malformed`), and gets no answer, when:

- it is not one JSON object;
- its `requestId` is missing or is not a whole number from 0 to 2^53−1 (`-1` is allowed only in a handshake). A value out of range is never rounded: `1e20` rounded to the largest id would make every later request look like a repeat;
- its `event` is not an array of strings;
- its `newPage` is present and not a boolean;
- its `clientKey` is present and not a string;
- its `appId` is present and not a string.

A `protocol` that is not a number is a version the host does not speak, and is refused as one (§6.1).

### 8.3 Examples

**The handshake** (§6.1):

```json
{ "requestId": -1, "newPage": true, "path": "/", "clientKey": "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE…", "protocol": 3,
  "appId": "3kTq9VxZ….Q7mLp2…" }
```

**The page's start** — event `-1` on the browser view, with the page's address — as the first message after the handshake, with the page's storage (ciphered values):

```json
{
  "event": ["7b32e816a191:0:-1"],
  "7b32e816a191:0": { "p.path": "/" },
  "requestId": 0,
  "storage": { "persistent-secure": { "<key>": "<Base64 ciphered value>" } }
}
```

**Back or Forward** — event `-2` on the browser view, with the entry's address in `p.path`.

**A view's event with an argument** — the WDC Store's cart row (`CartItemScope`, classId `c8a1f0e2b7d4`) changes its quantity, event `2`:

```json
{ "event": ["c8a1f0e2b7d4:5:2"], "c8a1f0e2b7d4:5": { "p.quantity": 2 }, "requestId": 7 }
```

**An event with no argument** — the cart's purchase (`CartScope`, classId `7eb485e5f843`, event `1`):

```json
{ "event": ["7eb485e5f843:3:1"], "requestId": 8 }
```

**The keep-alive** — event `2` on the browser view, a request of its own:

```json
{ "event": ["7b32e816a191:0:2"], "requestId": 9 }
```

---

## 9. Messages from the host

### 9.1 The answer

One JSON object. The host writes its fields in this order, each only when it has something to say:

| Field | Type | Meaning |
|---|---|---|
| `requestId` | number | Always. In an answer, the higher of the request's own id and the last request the host ran. In a write between answers (a flush, an action's progress), the last request answered, so the client never takes it for the answer to one still running. To a handshake, §6.1. |
| `serverKey`, `protocol` | string, number | Only in the answer to a handshake (§6.1). |
| `storage` | object | What the application changed in the page's storage since the last message (§14). Never in the answer to a handshake. |
| `uri` | string | The signed address the page shows (§13). |
| `uriReplace` | boolean | With `uri`, when the application asked: `true`, the address takes the place of the current history entry (§13). Absent otherwise. |
| `uriReplaceUnder` | string[] | With `uriReplace`, when the application named a place: the names of its places under that one, that one among them, sorted; the address takes the place of the entries just before the current one of those places too (§13). Absent otherwise. |
| `pending` | boolean | `true` while counted loads are on their way; `false` once, in the first message after the last one is answered (§9.3). |
| `scopes` | array | The views that changed, each whole or as a patch (§11). |
| `releasedViews` | array of vsids | The views the host let go of since its last message (§12), after the scopes that let go of them. |
| `activeViews` | array of vsids | Every view the host has, once after a handshake, except when a new page's session is made anew (§15.3); after the scopes. |

**When the host answers.** A request that brings an event under an id not run before is always answered, with its `requestId` alone when nothing changed: the client waits for the answer to what its user did. The message a session is made from is answered too (§7.2). Otherwise a message goes only when it has something to say.

**Example:**

```json
{
  "requestId": 7,
  "uri": "cart?sign=AbC123",
  "scopes": [
    { "#": "7eb485e5f843:3", "rowsViewIds": ["c8a1f0e2b7d4:5"], "total": 99.8 },
    { "#": "c8a1f0e2b7d4:5", "~": true, "quantity": 2 }
  ]
}
```

**How a write is built** ([ADR 0074](adr/0074-what-an-action-changes-while-it-runs-goes-out-before-its-answer.md), [ADR 0084](adr/0084-an-actions-progress-goes-at-once-with-the-address.md), [ADR 0092](adr/0092-only-the-presenters-code-waits-for-the-turn-when-the-host-writes.md)):

- **The derived state first.** When the application's turn of the actions is free, a write takes it and runs the presenters' `commitComputedState()` before it takes the dirty views, so what that changes goes in the same message. When an action holds the turn (a load's answer, an action the server started), the write goes at once without it, and a later flush computes it.
- **An action's progress.** While a message's events run, a view that changes makes the registry flush the session at once (at most once every 16 ms; what comes sooner goes with the 50 ms sweep). That write carries what changed so far (the WDC Store's login shows `loading` this way), the address when it was published, and `pending`, but not the derived state, which the answer computes once the events are done.
- **Not while a navigation is under way.** From the moment a navigation starts until its commit's effects ran, no write carries the screen (`scopes`, `releasedViews`, `activeViews`, `uri`): its screen is half built, or a failure will undo it. A write that a navigation started under, even one that ended before it was sent, does not go; what it held is owed again, whole. An answer then goes without the screen.
- **One write at a time.** The answer to a message and a flush take the same lock.
- **A view made while another is written** (the scope of a child presenter, a segment, a row, met for the first time) goes in the same message, whole: the scope already written refers to it.
- **A dirty view with nothing to patch** is left out of `scopes`.
- **A write that fails** to be built or sent leaves everything owed: the key and version, the address, the released views, `activeViews`, the storage changes and `pending`, and every view it held goes whole in the next one.

### 9.2 What the client does with an answer

For each message, in order: it drops from its queue the requests up to `requestId`; shows `uri` (§13); applies `scopes` (§11.3); then `releasedViews` and `activeViews` (§12); then keeps the `storage` changes, deciphered with the key of the socket the message came on (§14).

### 9.3 Pending loads

A presenter may load data off the turn of the actions (a `Delivery`, [ADR 0050](adr/0050-a-load-runs-off-the-turn-of-the-actions.md)): the screen goes out at once, and the load's answer comes later, in a flush. While any counted load is on its way, every message says `"pending": true`; the first message after the last one is answered says `"pending": false`, even when nothing else changed. A load that only completes the screen (`Delivery.complementary`) is not counted, and makes the host say nothing ([ADR 0055](adr/0055-a-load-the-screen-does-not-need-is-complementary.md)).

Both bridges **hold** a message that brings a `uri` and `"pending": true` (it follows a step of the user's), drawing nothing of it, and the messages after it, until one comes without `"pending": true`, 1000 ms pass, or the socket fails or closes; then they draw them all, in order, in one go ([ADR 0051](adr/0051-a-remote-client-holds-a-navigation-until-its-loads-come.md)). The user keeps seeing the screen they were on, and then sees the new one with its data. While it holds, the page shows it is busy (`submitting`, §16.4). A message with `"pending": true` and no `uri` is drawn at once, unless a hold is already running, which it then joins. Holding is the client's choice: a client that ignores `pending` draws the same screens, the new one first without its data.

---

## 10. Event codes, alerts and close codes

### 10.1 The browser view's events (classId `7b32e816a191`)

| Code | Declared in `BrowserScope` | What the host does |
|---|---|---|
| `-1` | `onStart`, reads `p.path` | Goes to the address (§13), then sends every view whole. A start that fails shows the unexpected-error alert; the page still draws what it has. |
| `-2` | `onHistoryChanged`, reads `p.path` | Goes to the address (§13). A failure is shown as a failed event is, by the application's `alertUnexpectedError` ([ADR 0111](adr/0111-a-failed-browser-navigation-is-shown.md)). |
| `1` | `onAlertOk` | Clears the alert on screen and runs what the alert was given to run when dismissed. |
| `2` | `onKeepAlive` | Extends the session's life (§16.2). It is no step of the user's: it is bound unguarded, publishes no address, and a message with no form data does not wait for the turn of the actions. |

Every other view's codes are its scope's: each event is a field the scope declares with its code and the form values it reads (`val onModifyQuantity = eventOf(2, FormParam.asInt("p.quantity"))`), and the presenter binds it (`scope.onModifyQuantity.bind { … }`) ([ADR 0073](adr/0073-events-are-declared-by-the-scope.md)). A code is unique within a scope. A code the scope does not declare, or one no presenter bound, is the client's mistake (§7.2). The WDC Store generates its clients' contract — each scope's fields and one sender per event — from these declarations (`:store-scripts:generateViewContract`, [ADR 0086](adr/0086-the-remote-views-contract-is-generated-from-the-scopes.md)).

### 10.2 The browser view's alert

The browser view's scope may carry `alertMessage: {"id": <number>, "args": [<string>, …]}`, absent from the whole scope (and `null` in a patch) when there is none.

- **From the host:** `RemoteBrowserPresenter.alert(action, code, args…)` shows an alert of the application's; `alertUnexpectedError` shows `id` `-1` with, as its one argument, the cause's message when there is one (none otherwise). What failed and the stack trace stay in the host's log. Each alert is a new value, so the same alert raised again is drawn again. Whether an application's `alertUnexpectedError` uses this alert is the application's choice: the WDC Store shows unexpected errors as a counted toast on its root scope instead ([ADR 0041](adr/0041-an-unexpected-error-is-a-counted-toast.md)).
- **From the client itself, when it stops:** `id` `-1` (`CLIENT_ALERT_ID`), its one argument the whole text: out of date (`This page is out of date. Reload it to continue.`), taken over (`This page was opened in another tab or window. Reload it to continue here.`) or insecure (`This page needs a secure connection (HTTPS) to work.`). These are the bridges' English defaults; an application may give its own, and the WDC Store's clients pass its catalog's texts in the user's language. A client tells this alert from the host's by whether it has stopped.

The view technology draws the alert and, when the user dismisses it, fires event `1` on the browser view. In a stopped page, that event is not sent: the bridge reloads the page.

The browser view's scope on the client also holds two fields the host never sends: `submitting` (§16.4) and `error`, the reconnection's attempt number, cause and countdown (§15.4). A whole browser scope from the host clears them until the client sets them again.

### 10.3 Close codes

| Code | Reason | When the host uses it | What the client does |
|---|---|---|---|
| `4001` | `reload_required` | The handshake's session id is missing, not one the host signed, or not of the path's route (§3); the path is no route (§7.1); or a handshake's `clientKey` is not a P-256 public key (§6.1). | Forgets the id kept in the tab and reloads the page, which asks for another (§15.5). |
| `4002` | `unsupported_protocol` | After the version's refusal (§6.1). | Stops: out of date. Does not reconnect. |
| `4003` | `capacity_exceeded` | A socket whose first message after the handshake would make a session on a host at its limit, or for a client address at its share of the sessions (§16.3). | Connects again as after any drop, waiting longer each time. |
| `4004` | `session_replaced` | Another socket of the same id took the session over (§7.2). | Stops, and tells the user the page was opened elsewhere. Does not reconnect or reload, which would take the session back. |
| `1011` | `session_not_made` | The session could not be made (§7.2). | Connects again as after any drop, with the same id, waiting longer each time. |
| `1008` | `handshake_timeout` | The socket sent no handshake within 10 s of opening (§7.2). | Connects again as after any drop. |

The application codes use the range reserved for applications (`4000–4999`); `1011` is the standard "internal error" code, and `1008` the standard "policy violation" code. Any other close is a dropped connection: the client connects again (§15.4).

---

## 11. How a scope is written

A scope is the state a presenter publishes for its view (`Scope.write`, in `framework-cube`; [architecture-cube.md](architecture-cube.md)). It goes as a JSON object.

### 11.1 The whole scope

- `"#"` first, the vsid.
- The fields follow in the order the scope declares them (`prop`, `keptProp`, `scopes`).
- `null` is left out. A blank string is left out. Numbers and booleans always go.
- A field that holds another scope goes as `"<name>ViewId"`, the vsid of the view that draws it (the browser view's `contentViewId`). A list declared with `scopes()` goes as `"<name>ViewIds"`, the vsids in order, an empty list included (`rowsViewIds`).
- A day, a moment of a day and a time of day (`LocalDate`, `LocalDateTime`, `LocalTime`) go as one ISO 8601 text each, the seconds always written: `"2026-12-29"`, `"2026-12-29T09:30:00"`, `"09:30:00"`, a fraction only when there is one ([ADR 0156](adr/0156-a-day-a-moment-and-a-time-travel-as-iso-text-typed-in-every-client.md)). An event's or a form field's value of these types is read strictly (`FormParam.asDate`, `asDateTime`, `asTime`): an empty one is none, and a text that is no day is the client's mistake (§7.2).
- Lists, maps and enums (by name) are written as themselves; a `ScopeValue` or an `Externalizable` writes itself. Inside lists, maps and values nothing is filtered. Any other type is refused when written: the scope must make it a `ScopeValue`.
- A plain `var` and the scope's events never go; every declared field does. What a presenter keeps for itself is no field of its scope.
- A form field's mark (`var cardError: M? by markOf(::card)`) is written as any field, under its own name, `"cardError"`.
- A scope's error is one field (`var error: ScopeError<M>? by prop(null)`), written `"error": {"code": <n>, "message": <the message, written as any value>}` and left out when there is none ([ADR 0049](adr/0049-the-error-a-scope-shows-is-one-field.md)).

### 11.2 Patches

A view writes its scope whole the first time, and afterwards **as a patch**: only the fields changed since the view's previous write. A patch has `"~": true` right after `"#"`:

```json
{ "#": "c8a1f0e2b7d4:5", "~": true, "quantity": 3, "name": null }
```

**What a patch carries:**

- Each field changed since the previous write. Every change takes a tick of a clock shared by all scopes; the view takes the clock before it writes, and the next patch carries what changed after it. A change the write misses is stamped after the clock was read, and goes in the next write: a value may go twice, none is missed.
- A field drawn again with `Scope.touch(property)` goes alone, with the value it holds ([ADR 0062](adr/0062-a-value-set-again-equal-is-no-change-and-a-field-is-drawn-again-alone.md)). A value set again equal to the one held (`==`) is no change. A value the view wrote with `setSilently` (what the user typed) is not stamped, and does not go.
- A field the whole scope would leave out (`null`, a blank string) goes as `null` under the name it would use. A field that ever held a scope may change kind, so a patch also clears its other name: holding a scope, it goes as `"<name>ViewId"` with `"<name>": null`; holding anything else, with `"<name>ViewId": null` (and `"<name>": null` when it is left out). The client then drops what the field held before under either name.
- A list declared with `scopes()` goes as `"<name>ViewIds"`, as in the whole scope.

**When the scope goes whole again:**

- the first write of a view (a scope that comes back to the screen gets a new view);
- a change no field can name (`Scope.changed()`);
- the client may have lost or misread what it had: a handshake on a started session (§15.3), the page's start (event `-1`), an event to a vsid the host does not know (§12), a write that failed (§9.1), and form data or an event the view could not take (§7.2).

### 11.3 On the client

A bridge keeps one binding per vsid (`ViewBinding`):

- a scope **without** `"~"` replaces the binding's values;
- a scope **with** `"~": true` is merged field by field: a field present replaces the one before, `null` removes it, an absent one stays;
- a scope for a vsid the client has no binding of gets a new, empty binding first;
- `"~"` is not kept among the view's values.

---

## 12. Who decides which views exist

The host does ([ADR 0089](adr/0089-the-host-says-which-views-exist.md)). The client never makes a vsid.

**On the host:**

- Each session keeps a map from vsid to view. A view is made the first time a scope that holds its scope is written (`viewOf`), registered in the map, and marked dirty for its first drawing. The browser view is made with the session.
- **Unknown vsids.** Form data for a vsid not in the map is ignored. An event for one makes the host send **every** view whole at the end of the message: the client lost track.
- **Dirty views.** A change of a scope marks its view dirty. The dirty views go in the answer to a message, or in the registry's flush: every 50 ms for what changed outside a message, at once (at most every 16 ms) for what a message's events change while they run.
- **Release.** Writing a scope is drawing it, and that is where a scope that left is noticed: each view remembers the views its fields referred to at its last write, and lets go of the ones it no longer refers to, with the views they referred to in turn, unless another view still refers to them. A released view's vsid goes in the next message's `releasedViews`, after the scopes. Nothing else releases a view; the presenters take no part.
- **Class ids.** A scope class that declares no `CLASS_ID` is refused, and so is one that declares the id another class of the session was drawn under, or the browser's: the client draws a view by the component registered under its id ([ADR 0077](adr/0077-each-scope-declares-the-id-of-its-client-component.md)).

**On the client** (`ViewGarbageCollector`):

- The view technology tells it when a view enters the screen (`mount`) and leaves it (`unmount`). The client collects on no timer of its own.
- `releasedViews`: each view is dropped now, or, if it is on screen, as soon as it leaves the screen.
- `activeViews`: every view the client has that is not listed is treated as released.
- A view the host sends is alive, whatever it said before (`sent`): a session made anew hands out the ids of the one before.
- The browser view is never dropped.
- A view that leaves the screen without being released stays: the host may still send it, and show it again.

---

## 13. Navigation and signed addresses

Navigation is the host's. The client shows the address the host gives, and sends it back unchanged; an address the host did not sign is not followed. Since the host both signs and checks, there is no key pair: HMAC-SHA256 with the signing key (§4).

**Out (host → client).** At the end of an action, and of a navigation's commit or rollback, the application calls `updateHistory()` (an action inside a navigation does not: the navigation does, when it ends). The host builds the intent of where the application is — its last place, with the parameters every live presenter publishes (the root of the places when there is none) — adds `sign = sign("address", intent.toString())` (§3) as a parameter, and keeps the result as the address. The address is the place's name and its query string (`CubeIntent.toString()`), such as `cart?sign=AbC123`. A message carries `uri` when the address was published since the last message that carried it (even if it is the same), when it changed, and in the first answer after a handshake; never in the answer to the handshake of a session not made yet. A message that answers nothing the user did (a keep-alive, a push of views alone) carries none.

**In (client → host).** The client sends the address it is at as `p.path`, with event `-1` (the page's start) or `-2` (Back or Forward), and as the handshake's `path`. The host (`safeGo`):

1. parses it and removes its `sign` parameter;
2. computes `sign("address", intent.toString())` over the rest, and compares it with the one removed, in constant time;
3. if they match, goes there; if not (an address typed or changed by hand, or the page's first load with no address yet), it stays where it is and publishes its own address again, so the client is corrected.

**In the browser's history** (both bridges, [architecture-react.md](architecture-react.md#websocket-protocol)): the address is shown as the page's hash. The page's first address, and the answer to a Back or Forward, take the place of the browser's entry (`replaceState`). Any other new address makes one entry per step of the user's (`pushState`): a step is one request of the user's, ended by the message that answers it; its first new address makes the entry, and its later ones (an action's progress, then its answer) take that entry's place. A dropped socket ends the step that ran. An address the page is at already adds nothing. An address that comes with `"uriReplace": true` (the application marked it: `CubeApplication.replaceHistoryEntry()`, `CubeKeys.flipReplacing()`; the host sends the flag with the first address written after the mark, a redirect inside the marked navigation included) takes the place of the current entry in any step; each push keeps the addresses of the entries before it, the last 32 (`history.state.trail`), and a marked address equal to the entry before goes back one entry instead (`history.go(-1)`), which sends nothing, since the page is at that address already ([ADR 0132](adr/0132-an-address-may-take-the-place-of-the-current-history-entry.md)). An address marked to take the place of the entries back to where a place began (`CubeApplication.replaceHistoryEntries(upTo)`, `CubeKeys.flipReplacing(upTo)`) also comes with `"uriReplaceUnder"`, the names of the places under `upTo`: the client counts the entries at the end of the trail whose place (the address's text before `?`) is one of them, then goes back to the entry before them when it is the address (`history.go(-(n + 1))`), or else to the earliest of them (`history.go(-n)`), and writes the address there. Every step back ends at its `popstate`, in both bridges, which read the user's Back and Forward at `popstate` too ([ADR 0169](adr/0169-small-forms-settled-by-the-review-of-the-deviations.md)), and sends nothing. While it is on its way, every address that comes, marked or not, only becomes the one written where it lands: none starts another step back or makes an entry, and one equal to where it lands is no address of the user's step it comes in, so the step's next address is a new entry (`showAddress` answers whether the address changed) ([ADR 0144](adr/0144-an-address-may-take-the-place-of-the-entries-back-to-where-a-place-began.md)). While a Back or Forward waits for its answer, an address in a message that answers an earlier request changes nothing. A Back or Forward made while the page is not connected is sent to the host neither then nor later, and the first address the host gives after it takes the place of the entry the browser is at (§15.4). The page's start reads its address from the hash (`/` when the hash is empty), and a `popstate` with another hash sends event `-2`.

This signature is the remote view's own. The Compose web view signs its addresses differently, on the client ([security-architecture.md](security-architecture.md#navigation-signing)).

---

## 14. What the page keeps: client storage

A remote application keeps its client storage in the user's browser ([ADR 0056](adr/0056-what-the-application-keeps-on-the-client.md)). On the wire there are three scopes:

| Wire scope | On the host (`RemoteClientStorage`) | In the browser (both bridges) | Lifetime |
|---|---|---|---|
| `session` | `clientStorage.session()` | `sessionStorage` | The tab: a reload keeps it, closing the tab ends it. |
| `persistent` | `clientStorage.persistent()` | `localStorage` | Across visits. |
| `persistent-secure` | `clientStorage.persistent().secure()` | `localStorage`, each value AES-GCM ciphered at rest | Across visits. |

**Rules:**

1. **Every value on the wire is ciphered with the connection key** (§6.3), in every scope. `persistent-secure` does not change that: it tells the client to keep the value protected at rest.
2. In the browser, a `persistent-secure` value is ciphered twice, with two keys: at rest, with an AES-256 key the page cannot export (`extractable: false`, kept in the origin's IndexedDB, database `_sec`, store `k`), and on the wire, with the connection key. At rest is the client's business, outside the wire contract. Without IndexedDB or Web Crypto, the secure values live in memory only.
3. There is no secure variant of `session` on the wire.
4. On the host, `persistent` and `persistent-secure` share one set of values; the host remembers which of the two each key is kept in, and a value that moves from one to the other is removed from the one it left.

**Namespace.** Each page keeps its keys under a prefix of its own, so that pages of the same origin keep apart: the TypeScript bridge takes it from `bridge.configure(namespace, options)` (React bindings) or `new ScopeCoordinator(namespace)`, the Kotlin bridge from `RemoteBridge(storageNamespace = …)`; the default is empty. The prefix is not on the wire: the client sends and receives the keys without it, and sends only the keys under its own prefix. The WDC Store's clients use `store.react:` and `store.react-kt:`.

**Reserved keys.** A key starting with `sec.` belongs to `persistent-secure` only: the browser clients keep the secure values under that prefix, next to the plain ones. The host refuses to write one in a plain scope, and leaves one out of what a client sends in a plain scope; a client leaves them out of what it sends in a plain scope and refuses one in a delta, with a warning in the console. In an empty namespace, the session scope also neither sends nor lets the host change the bridge's own keys (`app_id`, `app_reloaded_for_session`, §15.1).

**Client → host: the first message after each handshake** (never the handshake itself) carries what the page keeps, every value ciphered:

```json
"storage": {
  "session":           { "<key>": "<Base64 ciphered value>" },
  "persistent":        { "<key>": "<Base64 ciphered value>" },
  "persistent-secure": { "<key>": "<Base64 ciphered value>" }
}
```

A scope with nothing kept is left out, and so is the field when nothing is kept. The client sends it after every handshake, the first and each reconnection.

**What the host does with it:**

- **A session being made** takes it as its own, before its first navigation, which may read it (the WDC Store resumes a persistent sign-in this way). A change the application already made and has not sent, a removal too, wins. A value that does not decipher is left out.
- **A session the host still has** keeps its own copy and compares, scope by scope: a value the client lacks or holds otherwise goes to the client again, a key the client holds and the host does not is removed (`null`). A change already waiting to be sent stays as it is. A change written to a socket that was going away is not lost this way. A value the client holds that does not decipher, is no text or is blank is replaced by the host's, or removed when the host has none. A first message with no `storage` field, or with one that is no object, is a client that holds nothing: everything the host keeps goes to it again; this holds for the session of the next bullet too.
- **A session made from a message that was not its socket's first after the handshake** (its making failed on that one) does not know what the client holds: the next handshake's first message gives it the client's values for the keys it has not written, and removes nothing.

**Host → client: a delta**, in any message but the answer to a handshake:

```json
"storage": { "persistent-secure": { "<key>": "<Base64 ciphered value>", "<other key>": null } }
```

A string value is deciphered and kept; `null` (or an empty value), or a value that is not a string (a number, an object), removes the key. A value that does not decipher is refused. A change alone is enough for a flush to write a message. If building or writing the message fails, the changes go back, and a change made since wins. The client deciphers each delta with the key of the socket it came on, taken when the message is handled, and keeps the deltas in the order the messages came, once each message is drawn (a held message keeps its storage when the hold is released).

---

## 15. Reload and reconnection

The goal: for the user, a reload or a dropped network is the same session and the same screen.

### 15.1 What the page keeps for itself

| Key | Where | Why |
|---|---|---|
| `app_id` | `sessionStorage`, outside any namespace | The tab's session id: a reload finds the same session. |
| `app_reloaded_for_session` | `sessionStorage`, outside any namespace | Set while the page reloads for a refused id (`4001`), cleared when a handshake is answered (§15.5). |

### 15.2 A reload, on the client

1. The page loads; the bridge is made.
2. It reads `app_id` from `sessionStorage`; a tab with none asks for its own (§5).
3. It opens the secure storages (they decipher what they keep at rest) before its first message.
4. It numbers its requests from `0`, and says `"newPage": true` in its handshakes until one is answered.
5. It connects to `/dispatcher/{route}`, sends the handshake with its `appId` and the address it is at, and, once answered, its first message: the page's start (event `-1`, `p.path` from the hash) with its storage.

### 15.3 On the host

**A handshake on a session the host still has** reattaches the session to the new socket, with the new key, and:

- the next message carries the address, whatever the socket before was told;
- the queue of released views is cleared, and the answer carries `activeViews` instead: the full list supersedes every release, including any written to the dead socket ([ADR 0070](adr/0070-the-live-views-after-a-reconnection-and-a-limit-to-the-sessions.md));
- every view is sent whole.

The old socket's close, if it comes later, is ignored (§7.2).

**A session the host no longer has** (released after its socket closed, expired, or held by another instance) is made again from the first message after the handshake (§7.2), with what the page keeps and the address it is at. A page that is not new (`"newPage": false`) still holds the views of the session before: the answer that starts the session carries `activeViews` after its scopes, the views of the session made anew. Listed before the start, they would be the browser view alone, and the client would drop views the session is about to send under the same ids.

**Requests run once** ([ADR 0032](adr/0032-a-page-says-whether-it-is-new.md)). The session remembers the last request it ran, and a message whose `requestId` is not above it is not run. A handshake with `"newPage": true` starts that count again at `-1`; one with `"newPage": false` keeps it, whatever its `requestId`, and its answer tells the page the last request run. A session made anew starts at `-1`, and the message it is made from counts as run. If the answer to a handshake says a request above any the page made (the host ran, under this id, the requests of another page), the client numbers its next request after it.

**With several instances**, the registry tells its listeners of each session it makes and of each session whose client connects to it again (`onCreated`), and lets go of a session whose client went elsewhere, only if no socket holds it there (`releaseIdle`). The WDC Store's backend wires both to its instances' mesh, so the instance a tab left frees its copy ([running-several-instances.md](running-several-instances.md)).

### 15.4 Backoff, on the client

When the socket drops (any close but `4001`, `4002` and `4004`, or an error; a browser may tell an error and then the close, which count as one):

- the wait before attempt `n` is `min(2000 × n, 120000)` ms;
- a 1 s timer counts it down on the browser view's `error` field (`numAttempt` and `delay`, the time left), and connects again at `0`. The field is the client's own (the host never sends it) and, like every scope, holds data only: the socket's event stays out, since a view may copy its scope (the Solid bridge reconciles a `structuredClone` of it);
- an open socket stops the countdown (the attempt stays, with no time left) and keeps the count; the attempt goes once the handshake is answered, when the page takes events again. Only the host's first message after the handshake's answer starts the count again. A session the host cannot make closes right after the handshake (`1011`), so a count started again by the handshake's answer would retry it every 2 s;
- `connect()` tries at once.

**While not connected, the page takes no event of its views** ([ADR 0148](adr/0148-a-page-takes-no-event-while-its-connection-is-down.md)). A page is not connected from the drop until a handshake is answered, once one of its handshakes was answered: the span in which the browser's scope shows the attempt (`error`). Meanwhile a view's event makes no request and nothing of it waits for the connection; the bridge's `submit` and `submitSilent` return `false`. The form fields the views set for an event that had not gone are dropped at the drop, with the files they name, and none set meanwhile is kept; `chooseFiles` keeps no file and returns none. What the user did then never runs later, against a screen they no longer see, and no value from before the drop goes with an event after it. The page's own requests (its start, the keep-alive) are not refused, and the requests sent before the drop go again as said. A Back or Forward meanwhile is not sent either: the browser stays at the entry it went to, and the next address the host gives (the answer to the handshake on a started session brings it) takes that entry's place, so the page and the host agree again. A page whose handshake was never answered is not down: it has no view of the host's yet, and its start waits for the connection. The bridge tells no view that its event was refused. A page that stops (§10.2) forgets the files the user chose.

Messages held for pending loads are drawn when their socket drops (§9.3). The requests not answered go again after the next handshake, less the ones its answer says the host ran.

### 15.5 The reload guard

On `4001` on its current socket, the client removes `app_id` and reloads, so the new page asks the host for another id instead of reusing the refused one. It first sets `app_reloaded_for_session`. If the new page's id is refused with `4001` too, before any of its handshakes was answered, it does not reload again: it stops, out of date (§10.2). A handshake answered clears the mark.

---

## 16. Keep-alive, life, capacity and timers

### 16.1 Timers

| What | Value | Side | Where |
|---|---|---|---|
| WebSocket pings | 15 s | host (Javalin) | `DispatcherController` |
| Keep-alive (event `2` on the browser view) | 15 s after the last request; also when the page becomes visible again; sent 80 ms after it is asked for | client | `FlushRequestContext.ts`, `RequestChannel.kt` |
| Flush of what changed outside a message | every 50 ms | host | `RemoteApplicationRegistry.FLUSH_INTERVAL_MS` |
| Flush of an action's progress | at once, at most every 16 ms | host | `RemoteApplicationRegistry.FLUSH_SOON_GAP_NANOS` |
| Expiry sweep | every 30 s (the default of `init`) | host | `RemoteApplicationRegistry.init` |
| Session life without a message and without a socket | 3 min by default | host | `RemoteApplicationSupport.DEFAULT_LIFE_SPAN` |
| Wait for the client after a drop | 30 s | host | `RemoteApplicationSupport.GRACE_AFTER_DROP` |
| Wait for a socket's handshake | 10 s | host | `RemoteDispatcher.HANDSHAKE_TIMEOUT` |
| Hold of a pending navigation | at most 1000 ms | client | `PENDING_HOLD_MS`, `HOLD_MS` |
| Wait for a handshake before ciphering fails | 15 s | client | `KEY_TIMEOUT_MS`, `KEY_WAIT_MS` |
| Session id request | 10 s per attempt; waits from 1 s, doubling, up to 30 s | client | `ScopeCoordinator.ts`, `RemoteBridge.kt` |
| Reconnection | `min(2000 × n, 120000)` ms | client | `ReconnectController` |
| Busy flag (`submitting`) | §16.4 | client | `FlushRequestContext.ts`, `RequestChannel.kt` |

### 16.2 A session's life

Every message, and every handshake on a session that exists, gives the session its life span again. The expiry sweep releases a session past its life only if no open socket holds it; one with an open socket gets more life, so a page that stays open never expires.

- **A session that outlives its connection** (`RemoteApplication.keepsSessionWithoutConnection()`; in the WDC Store, a signed-in user's) waits for its client to reconnect until its life runs out without a message.
- **Any other session**, and every session when the life span is zero, waits 30 s for its client once its socket closed: a network that drops for a moment costs the page neither its session nor, on a host with a limit, its place. The sweep releases it then, if no socket took it meanwhile. One that came to outlive its connection meanwhile (a sign-in that ended after the drop) gets its whole life.

The life span is the registry's `sessionLifeSpan`, set before the host takes sessions (a session keeps the one it was made with). **The WDC Store** reads `server.sessionTtlSeconds` from its configuration: `0` keeps no session after its socket closes beyond the 30 s wait, a positive number is the life span in seconds, and the default is 3 minutes. Releasing a WDC Store session signs out its own sign-in on the server; the persistent sign-in stays in the browser ([ADR 0057](adr/0057-a-released-application-ends-its-session.md)).

### 16.3 Capacity

The registry's `maxSessions` limits the sessions alive at once, set before the host takes sessions (`RemoteHosting.withLimits(maxSessions, sessionTtlSeconds)`, which also sets the life span); `-1` (`UNLIMITED`), or any number below 1, is no limit. At the limit, `/api/session/init` answers `503 {"error":"capacity_exceeded"}`, and a socket whose first message after the handshake would make a session is closed with `4003`. With a limit, the check and the making are one step, so sessions asked for at the same moment never pass it. **The WDC Store** reads `server.maxSessions` (default: no limit).

**Per client address** (the address `TrustedProxies` resolves, as for the sign-in), so that one client cannot take every place, set with `RemoteHosting.withAddressLimits(sessionsPerAddress, sessionInitsPerMinute)`:

- at most `sessionsPerAddress` live sessions; the next one is closed with `4003` for that address only;
- at most `sessionInitsPerMinute` calls of `/api/session/init`, counted per clock minute (`PerMinuteLimit`); the next is answered `429 {"error":"too_many_requests"}` with `Retry-After`;
- `0`, or any number below 1, turns a limit off. **The WDC Store** reads `server.sessionsPerAddress` (default 50, high enough for an office behind one NAT) and `server.sessionInitsPerMinute` (default 60).

A socket that sends no handshake within 10 s is closed with `1008` (§7.2): an open socket holds nothing until it proves its session.

### 16.4 The busy flag

A bridge sets `submitting` on its copy of the browser view's scope while a request of the user's waits: it turns on 200 ms after the request goes out, and off when the answer is drawn or 15 s later at the latest. It stays off for the browser view's own events and for an event sent with `submitSilent` (a silent event, or a field of a form that goes at once, which the generated contract sends this way), and is on while a navigation is held for its pending loads (§9.3).

---

## 17. Implementing a host or a client

**What is fixed by the wire:**

- The session id's form and check (§3), and the init endpoint's answer (§5).
- The handshake of version 3, with the `appId`, its answer and its refusal (§6.1).
- The cryptography (§6.2, §6.3): ephemeral ECDH P-256 with keys as Base64 X.509 SubjectPublicKeyInfo; HKDF-SHA256 with the whole `appId` as salt and `wdc-cube-remote/aes-256-gcm/v1` as info; AES-256-GCM, 128-bit tag, a random 12-byte IV per value, `Base64(IV ‖ ciphertext ‖ tag)`.
- The path `/dispatcher/{route}`, the route being the first part of the `appId`.
- The fields of both directions (§8, §9), `"#"` and `"~"` in a scope (§11), and `"<vsid>:<code>"` split on the last `:`.
- The browser view's vsid and codes (§10.1), and the close codes (§10.3).
- The three storage scopes, all ciphered on the wire (§14).
- Signed addresses: a client echoes the address it was given, and never makes one (§13).

**What is free:**

- How the client keeps its storage at rest, and how it draws a view: the protocol sees only bindings by vsid and `submit(vsid, code)` with form data.
- The texts the client shows when it stops.

**Pitfalls:**

- Nothing but the handshake may go out before its answer: queue the rest.
- The first message on a socket must be the handshake's answer; one that is not closes the socket, and the client connects again.
- The ECDH shared secret is the raw 32-byte x-coordinate (what Web Crypto's `deriveBits(…, 256)` and the host's `KeyAgreement("ECDH")` give), not a hash of it.
- A scope without `"~"` replaces; with `"~": true` it is merged, and `null` removes. Applying a patch as a replacement loses every field it does not carry.
- A host must answer every request that brings an event the first time it comes, even when nothing changed: the client waits for it.
- A client drops a view only when the host releases it (or leaves it out of `activeViews`), and only once it is off screen.

**The conformance fixtures** ([conformance/README.md](../fontes/br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube.remote/conformance/README.md)) are the reference set: `host/*.json` (messages to send, answers to expect, against a small conformance application each host implements) and `client/*.json` (messages a client receives, what the user does, and what it must send, keep and drop). In this repository they run in `HostConformanceTest` and `HostConformanceOverWebSocketTest` (`remote.backend`), `ClientConformanceTest` (`remote.bridge.kotlin`) and `conformance.test.ts` (`remote.bridge.typescript`, each fixture with Web Crypto and with the pure JavaScript cryptography). A new rule gets a fixture there first.

---

## 18. Constants

Paths are under `fontes/br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube.remote/`, abbreviated: **B** = `remote.backend/src/main/kotlin/br/com/wdc/framework/cube/remote/`, **J** = `remote.backend.javalin/src/main/kotlin/br/com/wdc/framework/cube/remote/javalin/`, **T** = `remote.bridge.typescript/src/`, **K** = `remote.bridge.kotlin/src/jsMain/kotlin/br/com/wdc/framework/cube/remote/bridge/`. The WDC Store's are under `fontes/br.com.wdc.kt.store/`.

| Constant | Value | Defined in |
|---|---|---|
| Protocol version | `3` | B `RemoteProtocol.kt` (`VERSION`), T `constants.ts` (`PROTOCOL_VERSION`), K `RemoteBridge.kt` (`PROTOCOL_VERSION`) |
| Refusal | `{"requestId", "error": "unsupported-protocol", "protocols": [3]}` | B `RemoteProtocol.kt` (`UNSUPPORTED`, `SUPPORTED`) |
| Largest `requestId` | 2^53−1 | B `RemoteProtocol.kt` (`MAX_REQUEST_ID`) |
| `requestId` of a handshake that saw no answer | `-1` | B `RemoteProtocol.kt` (`NEW_PAGE`) |
| Close codes | `4001 reload_required`, `4002 unsupported_protocol`, `4003 capacity_exceeded`, `4004 session_replaced`, `1011 session_not_made`, `1008 handshake_timeout` | B `RemoteProtocol.kt` (`CLOSE_*`); the codes clients act on by name: T `constants.ts`, K `RequestChannel.kt` (`4001`, `4002`, `4004`) |
| Browser view classId | `7b32e816a191` | B `BrowserScope.kt` (`CLASS_ID`), T `constants.ts` (`BROWSER_VID`), K `RemoteBridge.kt` (`BROWSER_VID`) |
| Browser view vsid | `7b32e816a191:0` | B `RemoteBrowserPresenter.kt` (`BROWSER_VSID`), T `constants.ts`, K `RemoteBridge.kt` |
| Browser view events | `-1` start, `-2` history changed, `1` alert OK, `2` keep-alive | B `BrowserScope.kt`, T `constants.ts` (`ON_START`, `ON_HISTORY_CHANGE`, `ON_ALERT_OK`, `ON_KEEP_ALIVE`) |
| Route field of the start and the history | `p.path` | B `BrowserScope.kt` |
| Unexpected-error alert id; the client's own alert id | `-1` | B `RemoteBrowserPresenter.kt` (`ALERT_UNEXPECTED_ERROR`), T `constants.ts` (`CLIENT_ALERT_ID`) |
| vsid field; patch mark | `"#"`; `"~": true` | `framework-cube` `Scope.kt`; T `ViewBinding.ts` (`PATCH`) |
| Session id | `Base62(32 random bytes) + "." + sign("session-id", part1)` | B `RemoteAppSecurity.kt` (`SESSION_ID_BYTES`, `SESSION_ID_PURPOSE`) |
| `sign(purpose, text)` | first 16 bytes of HMAC-SHA256(key, UTF-8(purpose + "\n" + text)), Base62; purposes `session-id`, `address` | B `RemoteAppSecurity.kt` (`SIGNATURE_BYTES`, `ADDRESS_PURPOSE`) |
| Smallest signing key | 32 bytes | B `RemoteAppSecurity.kt` (`KEY_BYTES`) |
| HKDF info | `wdc-cube-remote/aes-256-gcm/v1` | B `RemoteDataSecurity.kt` (`INFO`), T `ChannelCrypto.ts` (`KEY_INFO`), K `DataSecurity.kt` (`INFO`) |
| Cipher | AES-256-GCM, 128-bit tag, 12-byte random IV, `Base64(IV ‖ ciphertext ‖ tag)` | B `RemoteDataSecurity.kt` (`IV_SIZE`), T `ChannelCrypto.ts` (`IV_LENGTH`, `TAG_LENGTH`) |
| Wait for a handshake before ciphering fails | 15 s | T `DataSecurity.ts` (`KEY_TIMEOUT_MS`), K `DataSecurity.kt` (`KEY_WAIT_MS`) |
| Init endpoint | `GET /api/session/init` → `{"appId": "…"}`; `503 {"error":"capacity_exceeded"}` at the limit; `429 {"error":"too_many_requests"}` past an address's share | J `SessionInitController.kt` (`PATH`) |
| Session id request | 10 s timeout; retry from 1 s, doubling, up to 30 s | T `ScopeCoordinator.ts`, K `RemoteBridge.kt` (`SESSION_ID_TIMEOUT_MS`, `SESSION_ID_RETRY_MAX_MS`) |
| WebSocket route | `/dispatcher/{route}` (and `/<context>/dispatcher/{route}`), route = the first part of the `appId`: Base62, at most 64 characters | J `DispatcherController.kt`, B `RemoteAppSecurity.kt` (`routeOf`, `isRoute`) |
| Upgrade checks | `403` for an `Origin` neither the host's own nor allowed, and, with `requireTls`, for a request not over TLS | J `UpgradePolicy.kt` |
| Handshake wait | 10 s, then `1008 handshake_timeout` | B `RemoteDispatcher.kt` (`HANDSHAKE_TIMEOUT`) |
| Subprotocol asked for by the clients | `wdc` | T `FlushRequestContext.ts`, K `RequestChannel.kt` |
| Pings | 15 s | J `DispatcherController.kt` |
| Storage scopes | `session`, `persistent`, `persistent-secure` | B `RemoteClientStorage.kt`, K `RemoteBridge.kt` |
| Key prefix reserved to `persistent-secure` | `sec.` | B `RemoteClientStorage.kt` (`SECURE_KEY_PREFIX`), T `ClientStorage.ts` (`SECURE_KEY_PREFIX`) |
| The bridge's own keys | `app_id`, `app_reloaded_for_session` (in `sessionStorage`) | T `ClientStorage.ts` (`SESSION_ID_KEY`, `RELOADED_KEY`), K `RemoteBridge.kt` |
| At-rest key store (browser) | IndexedDB database `_sec`, store `k` | T `EncryptedLocalStorage.ts` |
| Keep-alive | 15 s; 80 ms after it is asked for | T `constants.ts` (`KEEP_ALIVE_INTERVAL`), `FlushRequestContext.ts`; K `RequestChannel.kt` (`KEEP_ALIVE_INTERVAL`) |
| Hold of a pending navigation | 1000 ms | T `constants.ts` (`PENDING_HOLD_MS`), K `RequestChannel.kt` (`HOLD_MS`) |
| Busy flag | on after 200 ms, off after 15 s at the latest | T `FlushRequestContext.ts`, K `RequestChannel.kt` |
| Reconnection wait | `min(2000 × n, 120000)` ms, counted down every 1 s | T `ReconnectController.ts`, K `ReconnectController.kt` |
| Flush | every 50 ms; an action's progress at most every 16 ms | B `RemoteApplicationRegistry.kt` (`FLUSH_INTERVAL_MS`, `FLUSH_SOON_GAP_NANOS`) |
| Expiry sweep | 30 s (default) | B `RemoteApplicationRegistry.kt` (`start`) |
| Session life span | 3 min (default) | B `RemoteApplicationSupport.kt` (`DEFAULT_LIFE_SPAN`) |
| Wait for the client after a drop | 30 s | B `RemoteApplicationSupport.kt` (`GRACE_AFTER_DROP`) |
| No session limit | `-1` | B `RemoteApplicationRegistry.kt` (`UNLIMITED`) |
| Limits per client address | `sessionsPerAddress`, `sessionInitsPerMinute` (`0` = none) | B `RemoteHosting.kt` (`withAddressLimits`), `RemoteApplicationRegistry.kt` |
| WDC Store: signing key label | `wdc-store/remote-session-ids/v1`, under `security.jwt.secret` | `br.com.wdc.kt.store.view.remote/remote.host/src/main/kotlin/br/com/wdc/store/view/remote/RemoteSigningKey.kt` (`LABEL`) |
| WDC Store: session limits and life span | `server.maxSessions`, `server.sessionTtlSeconds`, `server.sessionsPerAddress` (50), `server.sessionInitsPerMinute` (60) | `br.com.wdc.kt.store.view.remote/remote.host/src/main/kotlin/br/com/wdc/store/view/remote/RemoteHostBootstrap.kt` |
| WDC Store: Kotlin/JS client's context | `remote.react.kotlin` (a folder of `deployment/` named `remote.*`) | `br.com.wdc.kt.store.view.remote/remote.views/remote.react.kotlin/deploy.sh`; found by `RemoteHostBootstrap.configure` (`RemoteHostModule.contextPathsUnder(deploymentDir, "remote.")`) |
| WDC Store: storage namespaces | `store.react:` (TypeScript client), `store.react-kt:` (Kotlin/JS client) | `br.com.wdc.kt.store.view.remote/remote.views/remote.react.typescript/src/scripts/index.tsx`, `br.com.wdc.kt.store.view.remote/remote.views/remote.react.kotlin/src/jsMain/kotlin/br/com/wdc/store/view/remote/react/kotlin/Main.kt` |
