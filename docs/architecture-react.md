# React Architecture — Remote View with Server-Side Presenters

## Contents

- [Overview](#overview)
- [Comparison: Local View vs Remote View](#comparison-local-view-vs-remote-view)
- [Module Structure](#module-structure)
- [Communication Cycle](#communication-cycle)
- [Session Establishment](#session-establishment)
- [WebSocket Protocol](#websocket-protocol)
- [The Remote Backend — The Bridge Between Presenter and Client](#the-remote-backend--the-bridge-between-presenter-and-client)
- [Scope Synchronization](#scope-synchronization)
- [Security](#security)
- [Session Management and Lifecycle](#session-management-and-lifecycle)
- [Advantages of the Remote View](#advantages-of-the-remote-view)
- [Ideal Use Cases](#ideal-use-cases)
- [Complete Example: Login Flow](#complete-example-login-flow)

---

## Overview

The React architecture implements a **remote view** in which the presentation layer (presenters) runs entirely on the server. The React client is responsible only for **rendering the interface**, with no business or presentation logic. All user interaction is sent to the server over WebSocket, and the server responds with the new scopes serialized as JSON.

The wire between the host and its clients, message by message, is specified in [remote-protocol.md](remote-protocol.md).

```mermaid
graph LR
    subgraph "Browser (Client)"
        REACT["React + MUI<br/>(pure rendering)"]
    end

    subgraph "Server (JVM)"
        SKEL["Remote host<br/>(one view per scope)"]
        PRES["Presenters<br/>(presentation logic)"]
        ACT["Actions<br/>(StoreApiImpls, in process)"]
        REPO["Repositories<br/>(JDBC data access)"]
        DB[(H2 or PostgreSQL)]
    end

    REACT <-->|"WebSocket<br/>bidirectional JSON"| SKEL
    SKEL <--> PRES
    PRES <--> ACT
    ACT <--> REPO
    REPO <--> DB
```

This contrasts with the Compose Multiplatform architecture, where the presenters run on the client and run the same actions over HTTP:

```mermaid
graph LR
    subgraph "Client (Desktop/iOS/Web/Android)"
        COMP["Compose UI"]
        PRES2["Presenters"]
        REST_C["HttpActionRunner"]
    end

    subgraph "Server (JVM)"
        REST_S["REST API<br/>(/api/products…, /api/purchases…)"]
        ACT2["Actions<br/>(StoreApiImpls)"]
        REPO2["Repositories"]
        DB2[(H2 or PostgreSQL)]
    end

    COMP <--> PRES2
    PRES2 <--> REST_C
    REST_C <-->|"HTTP/REST"| REST_S
    REST_S <--> ACT2
    ACT2 <--> REPO2
    REPO2 <--> DB2
```

---

## Comparison: Local View vs Remote View

| Aspect | Compose (Local View) | React (Remote View) |
|---------|---------------------|---------------------|
| **Presenter execution** | On the client | On the server |
| **Data access** | The server's actions over HTTP (`HttpActionRunner`) | The same actions in process (`LocalActionRunner`) |
| **Data latency** | HTTP round trip | Zero (same JVM) |
| **Session state** | On the device | On the server |
| **Client logic** | Presenters + UI | UI only |
| **Protocol** | HTTP/REST | WebSocket |
| **Data security** | Exposed API | Data never leaves the server |
| **Scalability** | Processing on the client | Processing on the server |
| **Offline operation** | Possible | Requires a connection |

---

## Module Structure

```mermaid
graph TB
    subgraph "Client (TypeScript)"
        RC["remote.react.typescript<br/>React + MUI + Vite"]
        BRG["wdc-cube-kotlin-remote-bridge(-react)<br/>Protocol client + React bindings (framework)"]
    end

    subgraph "Client (Kotlin/JS)"
        RK["remote.react.kotlin<br/>Kotlin + React + MUI"]
        BRK["framework-cube-remote-bridge(-react)<br/>Protocol client + React bindings (framework)"]
    end

    subgraph "Server (Kotlin/JVM)"
        BACK["backend<br/>Javalin HTTP/WS"]
        SKEL["remote.host<br/>The Store's remote application"]
        FCR["framework-cube-remote-backend<br/>Remote backend: sessions, views, protocol<br/>(+ backend-javalin: the routes)"]
        PRES["presentation<br/>Presenters (KMP commonMain)"]
        PERS["persistence<br/>Repositories jOOQ + action handlers"]
        PERSR["api.rest<br/>HTTP API: actions"]
        DOM["domain<br/>Entities + Interfaces"]
        CUBE["framework-cube<br/>MVP Engine"]
    end

    RC --> BRG
    BRG <-->|WebSocket| BACK
    RK --> BRK
    BRK <-->|WebSocket| BACK
    BACK --> SKEL
    BACK --> FCR
    SKEL --> FCR
    FCR --> CUBE
    BACK --> PERSR
    SKEL --> PRES
    PRES --> DOM
    SKEL --> PERS
    PERS --> DOM
    SKEL --> CUBE
    PRES --> CUBE
```

| Module | Role |
|--------|-------|
| **remote.react.typescript** (npm) | The Store's views in React/TypeScript with Material UI, registered by vid with the bridge. Bundled with Vite (`pnpm run build`; the TypeScript projects are one pnpm workspace, `fontes/pnpm-workspace.yaml`) into the work directory's `deployment/remote.react.typescript`, a context the backend serves at `/remote.react.typescript/`. |
| **TypeScript bridge** (`wdc-cube-kotlin-remote-bridge` + `wdc-cube-kotlin-remote-bridge-react` + `wdc-cube-kotlin-remote-bridge-solid`, framework, `br.com.wdc.kt.framework.cube.remote/remote.bridge.typescript`, `.react`, `.solid`) | The client side of the protocol, with no UI technology: the WebSocket session and reconnection, the security handshake and cipher, the scopes of the views (`ViewBinding`), event delivery, the release of views (`ViewGarbageCollector`). Its React bindings (the default `bridge`, `register(Emitter, View)`, the hooks, `BaseViewClass`, typed by the scope's emitter: [ADR 0127](adr/0127-a-view-is-registered-and-bound-by-its-scopes-emitter.md)) are a package of their own; its Solid bindings, with the same API and each scope a store drawn again field by field ([ADR 0129](adr/0129-the-typescript-bridge-has-a-solid-side.md)), are a third, which the Store does not use. Imported from source by Vite aliases (and tsconfig `paths`); the peer dependency, React, comes from the shell's `node_modules`. |
| **remote.react.kotlin** (`:view-remote-react-kotlin`) | A second client of the same server, written in Kotlin with React and MUI (kotlin-wrappers) and compiled to JS by the Kotlin toolchain: the same `CLASS_ID`s, fields and event codes as the TypeScript client, from the same generated view contract. Deployed by its `deploy.sh` to the `remote.react.kotlin` context (`/remote.react.kotlin/`). |
| **Kotlin bridge** (`:framework-cube-remote-bridge` + `:framework-cube-remote-bridge-react`, framework) | The client side of the protocol in Kotlin/JS, with no UI technology: `RemoteBridge` (session, handshake, WebSocket, history, events), `RemoteScope` (a scope read by name). Its React bindings (`RemoteViews`, `useView`, `remoteView`, with kotlin-wrappers) are a module of their own. |
| **Remote backend** (`:framework-cube-remote-backend` + `:framework-cube-remote-backend-javalin`, framework) | The server side of the protocol, for any Cube application and free of web-server code: the sessions (`RemoteApplicationRegistry`), each one's work (`RemoteApplicationSupport`: views, dispatch, answer, signed history, life), one `RemoteViewImpl` per scope, the browser tab (`BrowserScope`, `RemoteBrowserPresenter`) and the keys and cipher (`RemoteAppSecurity`, `RemoteDataSecurity`). Its routes on Javalin (`DispatcherController`, `IndexHtmlController`, `SessionInitController`) are a module of their own. |
| **remote.host** (`:view-remote-host`) | The Store as a remote application: `RemoteStoreApplication` (the Store's application, implementing `RemoteApplication`, with its registry; each scope declares its own `CLASS_ID`), plus the client bundle. |
| **backend** (`:backend`) | Javalin server that hosts the WebSocket (`/dispatcher/{route}`), serves the web clients (each folder of `deployment/` at its context, the React clients among them), and exposes the HTTP API (the actions, for Compose and native clients) and the products' images (`ImageController`, `GET /image/product/{productId}.png`, for every view). |
| **presentation** (`:store-presentation`) | Shared presenters (KMP commonMain) — the same code used by both React and Compose. |
| **persistence** (`:store-persistence`) | jOOQ implementation of the repositories (H2 or PostgreSQL). |
| **api** (`:store-api`) and **api.impl** (`:store-api-impl`) | The contracts of the presentation's actions (`StoreApi`), and what the server does for each (`StoreApiImpls`) — which the remote host's presenters run in process (`RemoteStoreApplication.runner`, a `LocalActionRunner`, under the application's `actions`), for the signed-in user. |
| **api.rest** (`:store-api-rest`) | The HTTP API: the actions, each at its own route under `/api`, used by Compose and native clients via `api.client` (`:store-api-client`), and its document. |

---

## Communication Cycle

```mermaid
sequenceDiagram
    participant Browser as React Client
    participant WS as WebSocket
    participant Dispatch as RemoteApplicationSupport (dispatch)
    participant ViewImpl as RemoteViewImpl (login)
    participant Presenter as LoginPresenter
    participant Repo as UserSession → session's actions (in process)
    participant Response as RemoteApplicationSupport (respond)

    Browser->>WS: JSON with event and formData
    WS->>Dispatch: parses request
    Dispatch->>ViewImpl: syncClientToServer(formData)
    ViewImpl->>Presenter: scope.sync(formData) (the scope's form fields; the login has none: its values are the event's)
    Dispatch->>ViewImpl: submit(eventCode=1, ...)
    ViewImpl->>Presenter: scope.dispatch(1, formData) → onEnter
    Presenter->>ViewImpl: scope.loading = true (markDirty)
    participant Flush as RemoteApplicationSupport (flushDirtyViews)
    Note over Flush: flushed at once (flushSoon, ≥ 16 ms apart), while the events run:<br/>the loading goes out, under the last request answered
    Flush-->>Browser: scope with loading: true
    Presenter->>Repo: app.session.signIn(user, pass)
    Note over Repo: SCRAM exchange in the same JVM<br/>no network round trip
    Repo-->>Presenter: SignedIn
    Presenter->>ViewImpl: update() via markDirty (the scope asks)
    Response->>Presenter: app.commitComputedState() (every live presenter)
    Response->>ViewImpl: writeScope(json)
    ViewImpl-->>WS: JSON with updated scopes
    WS-->>Browser: scopes of the dirty views
    Browser->>Browser: applies scopes and re-renders
```

The client sends the event, the server runs it and answers with the new scopes; what the events change while they run may go out before the answer (below). There are no intermediate REST calls.

**What an action changes while it runs goes out before its answer** ([ADR 0074](adr/0074-what-an-action-changes-while-it-runs-goes-out-before-its-answer.md), [ADR 0084](adr/0084-an-actions-progress-goes-at-once-with-the-address.md)): while a message's events run, a view that changes makes the registry flush its session at once (`flushSoon`, at most once every 16 ms; sooner changes go with the 50 ms sweep). The write carries what the events changed so far (the login's `loading`, while the sign-in waits on the server) under the id of the last request answered, so the client does not take it for the answer. Like any message, it carries the address when it changed or a navigation was accepted, and `pending` when counted loads are on their way. Nothing is flushed while a navigation is under way (`CubeApplication.isNavigating`), from the moment it takes the slot until the effects of its commit ran, whether a message runs it or an action the server started: its screen is half built, or a failure will undo it. Once it ends, the next write brings its screen with its address and, when it started counted loads, `pending`, so the client holds it as it holds an answer ([ADR 0051](adr/0051-a-remote-client-holds-a-navigation-until-its-loads-come.md)). A progress leaves the presenters' derived fields (`commitComputedState`) to the answer, which computes them once the events are done, if the turn of the actions is free then. Outside a message, what changed goes at once too, also while an action the server started holds the turn (the answer of a `Delivery`). Only the presenters' code waits for the turn ([ADR 0092](adr/0092-only-the-presenters-code-waits-for-the-turn-when-the-host-writes.md)). The derived fields are computed by the first write that finds the turn free, and the address is read where the application publishes it, at the end of an action or of a navigation. A write never waits for the turn: not the answer to a message once its events ran, not the answer to a handshake, not a flush. One built while a navigation starts does not go, and an answer then goes without the screen. One write at a time (the answer and a flush take the same lock); the handshake and the start of a session are never flushed into. The client makes one entry in the browser's history per step of the user's (each request of the user's; a dropped socket ends the one that ran): an address in a progress makes the step's entry, and the step's later addresses take its place.

---

## Session Establishment

The session is established in two steps: the page gets a session id signed by the host, and each WebSocket connection agrees on a key for sensitive values.

```mermaid
sequenceDiagram
    participant Browser as Browser
    participant Server as Server

    Browser->>Server: GET /remote.react.kotlin/index.html (the client's context)
    Browser->>Server: GET /api/session/init (a tab that holds no id)
    Server-->>Browser: {"appId": random.HMAC(random)}

    Browser->>Server: WebSocket /dispatcher/route (the id's part before the dot; Origin checked before the upgrade)
    Browser->>Browser: Generates an ephemeral ECDH P-256 key pair
    Browser->>Server: hello with appId, clientKey (its public key), protocol (its version) and newPage
    Server->>Server: Checks the appId's HMAC and its route; no session yet: the dispatcher runs the handshake alone
    Server->>Server: Generates its own pair, derives the key:<br/>ECDH, then HKDF-SHA256 (salt = appId)
    Server-->>Browser: serverKey and protocol (no address, no scopes)
    Browser->>Browser: Derives the same key
    Browser->>Server: First message: the browser's start (or a keep-alive)<br/>and storage, what the page keeps, ciphered
    Server->>Server: The registry makes the application (RemoteStoreApplication) from it,<br/>which takes the storage, then the first navigation<br/>(the Store resumes a kept sign-in)
    Server-->>Browser: Signed address and initial scopes (views)
```

The `appId` is `{random}.{HMAC-SHA256("session-id\n" + random), first 16 bytes}` (`RemoteAppSecurity`, Base62; an address is signed the same way for the purpose `address`): only the server holds the HMAC key, so session ids cannot be forged. A tab that holds no id asks the host for its own (`GET /api/session/init`, `SessionInitController`), each answer another, and keeps it in its `sessionStorage`, so a reload finds the same session; a host that does not answer is asked again, waiting up to 30 s between attempts. The page itself carries no id: two tabs that load at the same instant never share one ([ADR 0058](adr/0058-each-tab-asks-for-its-own-session-id.md)). The socket opens at `/dispatcher/<route>`, the id's part before the dot, and the whole id goes in its handshake (`appId`): no proxy or access log records it, and the route alone opens nothing. A socket whose handshake names an id the host did not sign, or one of another route, is closed with code 4001 before it reaches any session; one that sends no handshake within 10 s is closed with 1008 ([ADR 0147](adr/0147-a-socket-proves-its-session-in-the-handshake-and-the-host-guards-the-upgrade.md)). The key is the one the host is given (`RemoteAppSecurity(secret)`, required; the same on every instance that serves the same clients) ([ADR 0069](adr/0069-a-remote-host-signs-with-the-key-it-is-given.md)). Neither side keeps a long-lived key for the cipher: every connection makes new key pairs, so a recorded session cannot be deciphered later.

**A session starts with the first message after its handshake** ([ADR 0056](adr/0056-what-the-application-keeps-on-the-client.md)). The host's `RemoteDispatcher` answers the handshake of a session it does not have with its key and version alone, and makes the session from the next message, which brings what the page keeps for the application (`storage`) ([ADR 0082](adr/0082-the-hosts-protocol-is-in-its-core-and-a-session-is-made-from-the-first-message.md)): the Store reads the persistent sign-in there and takes the user to the Home instead of the login. Until then the answer to the handshake carries only the host's key and version; the answer to the first message brings the address and the screen, even when that message changed nothing. A handshake on a session that already started is answered as before, with the address and every view. Both bridges send, right after the handshake's answer, the requests that waited — on a new page, the browser's start with the page's address — or a keep-alive when none waits, so that the storage always goes.

---

## WebSocket Protocol

Version 3 (a scope after its first write goes as a patch, [ADR 0061](adr/0061-a-scope-goes-as-a-patch-of-what-changed.md); the session id goes in the handshake, [ADR 0147](adr/0147-a-socket-proves-its-session-in-the-handshake-and-the-host-guards-the-upgrade.md)). The client sends its version in the handshake (`protocol`, with `appId` and `clientKey`); the host answers with the version it speaks, or — to a handshake with another version or none, and to any message before an accepted handshake — with `{"error": "unsupported-protocol", "protocols": [3]}`, after which the client stops and tells the user the page is out of date. The full specification, message by message, and the shared fixtures every host and client runs, are in [conformance/](../fontes/br.com.wdc.kt.framework/br.com.wdc.kt.framework.cube.remote/conformance/README.md).

**One page per session** ([ADR 0028](adr/0028-one-page-per-remote-session.md)). A connection another replaces is closed by the host with code 4004; the bridge stops and tells the user that the page was opened in another tab (the Store's clients say it in the user's language, `connection.replacedPage`). A session attached to a closed connection expires like one with none; a message before any handshake makes no session; a request with an event is answered the first time it comes, even when nothing changed. Session ids and addresses are signed by the same key for different purposes (`session-id`, `address`) ([ADR 0083](adr/0083-details-of-the-remote-host-and-clients.md)): a host on an earlier version does not accept what this one signed, nor this one what it did, so instances behind one address are deployed together.

**A request runs once** ([ADR 0032](adr/0032-a-page-says-whether-it-is-new.md)). A `requestId` is a whole number from 0 to 2^53−1, growing; the handshake carries the last one the page saw answered (`-1` when none) and the host answers it with the last one it ran. A message whose `requestId` is not above the last one run — the client sends anew, on a new socket, what it saw no answer to — is not read again. The handshake's `newPage` tells a page just loaded, whose count starts again, from one that reconnected before any answer reached it.

**The close codes.** The host closes a socket with **4001** when it does not accept the session id (it did not sign it, or its signing key changed): the bridge forgets the id it kept and reloads the page, which asks the host for another; refused again before the host answered a handshake, it stops instead of reloading forever, and tells the user the page is out of date. It closes with **4002** a client it does not speak to (after `unsupported-protocol`): the page is out of date, and does not reconnect. It closes with **4004** the connection another one took the session from: that page stops — no more requests, no reconnection, no reload — and says so. A handshake whose `clientKey` the host cannot read is closed with **4001** too, and the host forgets the key of the connection before. The codes are the same for every host and client ([ADR 0063](adr/0063-one-wire-for-every-host-and-client.md)). It closes with **1011** (`session_not_made`) a connection whose session could not be made, because its first navigation failed: the session is let go of, and the bridge connects again with the same id, as after a drop; the message after its next handshake makes the session, with what the page keeps and the address it is at ([ADR 0060](adr/0060-a-session-that-could-not-be-made-closes-with-1011.md)). A start or a move through the history that fails on a session that exists is shown as a failed event is, by the application's `alertUnexpectedError` ([ADR 0111](adr/0111-a-failed-browser-navigation-is-shown.md)). It closes with **4003** (`capacity_exceeded`) a socket that would make a session when it already has its most alive (`server.maxSessions`; the request for an id answers `503 {"error":"capacity_exceeded"}` then), or when the client's address already has its share (`server.sessionsPerAddress`, default 50; past `server.sessionInitsPerMinute`, default 60, the request for an id answers `429` with `Retry-After`): the bridge connects again later, as after a drop ([ADR 0070](adr/0070-the-live-views-after-a-reconnection-and-a-limit-to-the-sessions.md)). Any other close is a connection that dropped: the bridge connects again, waiting longer after each failed attempt (`min(2 s × n, 2 min)`), and shows it meanwhile on the browser's scope (`error`). An attempt counts as failed until the host answers past the handshake: the answer to a handshake alone does not start the count again, so a session the host keeps failing to make is tried less and less often.

**What the page keeps** ([ADR 0056](adr/0056-what-the-application-keeps-on-the-client.md)). A remote session keeps the application's client storage in the user's browser. On the host, `RemoteApplicationSupport.clientStorage` (`RemoteClientStorage`) holds the session's copy in three scopes — `session` (the tab's `sessionStorage`), `persistent` (the site's `localStorage`) and `persistent-secure` (the persistent storage's secure view, which shares its values on the host but is kept apart, ciphered at rest, by the client) —, and `RemoteStoreApplication` gives them as its `clientSessionStore()` and `clientPersistentStore()`. The protocol's `storage` field carries them, each value ciphered with the connection's key:

- The client sends what it keeps in the first message after each handshake (never in the handshake itself; no field when it keeps nothing). A session being made takes it; a session the host still has keeps its own copy and sends the client what differs from it (a value the client lacks or has otherwise, the removal of one it should not have), so that a change written to a socket that was going away is not lost. A value that does not decipher is left out, or, for a session that stands, replaced. Nothing limits how many entries or how long they are, beyond the size of a WebSocket message.
- The host sends what changed in the next message it writes (not in a handshake's answer), `null` for a removal; a change alone is enough for a flush to write one. If building or writing the message fails, the changes go back, and a change made since wins.
- The client keeps what it gets in the order the messages come: a value is kept, `null` removes the key, and so does a value that is not a text (it is not deciphered); a value that does not decipher is refused, and so is a key of the secure view's own (`sec.`) in a plain scope. A message's storage is kept once its scopes are drawn, not as it arrives: a held message (`pending`) has its storage kept when the hold is released.

Each page keeps its keys under a namespace, so that pages of the same origin keep apart: the TypeScript bridge takes it from `bridge.configure(namespace, options)` (React bindings, called before the bridge is first used) or `new ScopeCoordinator(namespace)`, the Kotlin bridge from `RemoteBridge(storageNamespace = …)`. The Store's pages use `store.react:` and `store.react-kt:`. The secure view writes the same format in both bridges and in `framework-commons`' `BrowserClientStorage` (AES-256-GCM under a key the page cannot export, kept in IndexedDB).

**When a bridge stops** — the host refused its protocol version or, twice, its session id; another page took the session over; or the browser cannot make the key pair of the connection — it sends nothing more and shows the reason in the browser's alert, whose OK reloads the page. The texts are English by default and the application may replace them; the Store's clients pass the catalog's `connection.outdatedPage`, `connection.replacedPage` and `connection.insecurePage`, in the user's language. A page on plain HTTP, which has no Web Crypto, does not stop: the bridges cipher with a pure JavaScript cryptography ([ADR 0075](adr/0075-a-page-on-plain-http-ciphers-with-pure-javascript.md)). A browser that cannot make the key pair at all stops before sending its handshake ([ADR 0096](adr/0096-the-core-and-the-remote-view-take-the-better-form.md)). A page that stopped does not connect again.

### Client → Server (User Event)

```json
{
  "requestId": 42,
  "event": ["c677cda52d14:1:1"],
  "c677cda52d14:1": {
    "userName": "admin",
    "password": "<AES-GCM encrypted, Base64>"
  }
}
```

- **`event`**: list of `vsid:eventCode` (which view and which action)
- **`vsid`**: view instance identifier (`hexVID:instanceNumber`)
- **`storage`**: only in the first message after a handshake — what the page keeps, by scope, each value ciphered with the connection's key (above)
- **Form data**: indexed by `vsid`; a field the view marks as secret (`setSecretFormField(vsid, name, value)` in both bridges) is ciphered when its request goes out, with the key of the socket it goes on — sent again after a reconnection, it is ciphered again

### Server → Client (Scope Response)

```json
{
  "requestId": 42,
  "uri": "home?sign=…",
  "scopes": [
    {
      "#": "473dbdd7a36a:3",
      "productsPanelViewId": "a1b2c3d4e5f6:4",
      "purchasesPanelViewId": "b3c4d5e6f7a8:5",
      "nickName": "John Smith",
      "cartItemCount": 0
    },
    {
      "#": "a1b2c3d4e5f6:4",
      "products": [...]
    }
  ],
  "releasedViews": ["c677cda52d14:1"]
}
```

- **`scopes`**: only the views that changed (dirty tracking); each goes whole the first time its view writes it, and after that as a patch of the fields changed since the view's previous write (`"~": true`): the client merges it field by field — a field present replaces the one before, `null` removes it, an absent one stays. A field the whole scope would leave out goes as `null` in a patch, under the name it would use (`contentViewId`). A field drawn again with the value it holds (`Scope.touch`) goes alone in the patch. The whole scope goes again on a change no field sees (`Scope.changed()`), when the client may have lost what it had (a new connection, an answer that did not go, an event to a view it should no longer have), and when what it sent was not taken (the view drawn again as the host has it). A view with nothing to patch writes nothing.
- **`uri`**: the current navigation fragment, signed (for the browser history: the page's first address and the answer to a Back or Forward take the place of the browser's entry, any other address is a new entry, once per step of the user's: the step's first new address makes its entry, and its later ones, an action's progress and then its answer, take the place of that entry; an address with `uriReplace: true`, which the application asked for, takes the place of the current entry, or goes back to the entry before when it is that address ([ADR 0132](adr/0132-an-address-may-take-the-place-of-the-current-history-entry.md)); with `uriReplaceUnder`, the names of the places whose entries go too, it takes the place of the entries just before the current one of those places as well, going back to the entry before them when it is that address, or else to the earliest of them, which gets the address ([ADR 0144](adr/0144-an-address-may-take-the-place-of-the-entries-back-to-where-a-place-began.md)); the address the page is at adds none; while a Back or Forward waits for its answer, an address from before that answer changes nothing); in the first message after the host published it again (a navigation, an action, a load's answer), in one whose address changed, in the answer to the message that starts a session and in the answer to a handshake on a started session (not in the answer to a session's first handshake), not in a keep-alive's answer or a push of views alone (ADR 0055)
- **`pending`**: after `uri`; `true` while a load off the turn of the actions is still on its way (the Home's products, ADR 0050), and `false` once in the first message after the last one is answered — with no `scopes` if nothing else changed; left out otherwise. Both bridges hold a message that says `pending: true` and brings a `uri`, keeping the previous screen and the page busy, along with the messages after it; they draw them all together, in order, when one without `pending: true` comes, after 1 second, or when the socket fails or closes, so the user does not see an empty screen first (ADR 0051). Which loads count is the presenter's to say: a load that only completes the screen (`Delivery.complementary()`, as the Home's purchase history) does not make the host say `pending`, and is drawn when it comes (ADR 0055)
- **Fields**: in the scope's declaration order, after `#` (the view instance; a name no field of a scope can have, unlike `id`); `null` and blank strings are left out, numbers and booleans always go, the scope's events never go (the login's password is no field: it is an argument of the login's event)
- **References between views**: `*ViewId` fields point to other views, `*ViewIds` fields to a list of views (the cart rows, `rowsViewIds`, empty included). A view created while writing a message (a scope sent for the first time) goes out in the same message
- **`storage`**: what the application changed in the page's storage since the last message, by scope, each value ciphered with the connection's key, `null` for a removal; never in a handshake's answer (above)
- **`activeViews`**: once, in the first answer after a handshake on a session that had started, or of a page that is not new, the ids of every view the server has. A `releasedViews` sent on the socket that dropped may have been lost with it: the client drops every view it has that is not listed (the browser's view excepted), as if it had been released ([ADR 0070](adr/0070-the-live-views-after-a-reconnection-and-a-limit-to-the-sessions.md)).
- **`fileRequests`**: the files a presenter asked to read, of those the user chose in an event (`FormParam.files`, `ChosenFile`): `[{"request", "id", "limit", "head"?}]`. The client answers at once, also while it holds a pending message, in binary frames on the same socket: four bytes (big-endian) with the length of a JSON header, the header — `{"request", "last"}` for a piece of at most 32 KiB, `{"request", "failed": "tooLarge" | "unreadable" | "gone"}` for a refusal — then the bytes. The frames go only while that socket is the page's: a piece ready after it dropped goes on no socket, and the file stays kept. It forgets a file once it sent it whole; the host cuts a file at its limit and drops a frame that does not parse or answers no request ([ADR 0135](adr/0135-files-go-over-the-remote-channel.md)).
- **A download** a presenter offers (`Download`) is written as `{"name", "type", "url", "inline"?}`: `url` is relative to the session's address, `download/<id>?exp=<s>&sig=<hmac>`, signed for that session and valid one hour, served under `/dispatcher/<route>/` so it reaches the session's instance. A `downloadProp()` is saved once (`saveDownload`) and empties once the file was fetched.
- **`releasedViews`**: the ids of the views the server released since the last message (their scopes left the screen), after `scopes`, only when there are any. The server will never send them again; the client drops each one at once, or as soon as it leaves the screen if it is still mounted

---

## The Remote Backend — The Bridge Between Presenter and Client

Presenters do not create views; the framework knows only scopes. The remote backend (`framework-cube-remote-backend`) is a rendering technology of its own. An application becomes remote by implementing `RemoteApplication` and holding a `RemoteApplicationSupport`, which does the session's work: the view of each scope on the client's screen, one `RemoteViewImpl` per scope, carrying the id of the client component that paints it. Each scope declares that id (`companion object { const val CLASS_ID = "c677cda52d14" }`), and the host reads it by reflection the first time it draws the class, so there is no catalog to keep; the framework's dialogs declare theirs. A class that declares the id another class was drawn under, or the browser's, is refused, per session, naming both, and a scope that declares none is refused by name; the Store's `ScopeClassIdTest` walks every scope of the presentation and finds either at build time ([ADR 0077](adr/0077-each-scope-declares-the-id-of-its-client-component.md)). No scope has a view class of its own:

```kotlin
class RemoteStoreApplication(id: String, hosting: RemoteHosting<RemoteStoreApplication>) :
    StoreApplication(), RemoteApplication {

    companion object {
        /** The Store's remote sessions: the backend makes one hosting, with its key, and serves its registry. */
        fun hosting(security: RemoteAppSecurity): RemoteHosting<RemoteStoreApplication>
    }

    override val remote = hosting.attach(this, id, content = rootScope)

    // the client's hooks go to the browser: the loads on the session's I/O threads, the files the user chose, the
    // ciphered password, the tab's storage (the cart) and the site's (the persistent sign-in, secure view), the address,
    // and `pending: false` once the loads off the turn are answered
    init { useHost(remote.clientHost()) }

    override fun keepsSessionWithoutConnection() = subject != null   // a signed-in user's session waits for the client
    override fun release() = remote.release { super.release() }   // once: the session, then the application
    // alertUnexpectedError: the root's, as in every technology — RootScope.errorMessage (a catalog message) and
    // errorSeq, which both clients show as a toast, one per error; StoreApplication.release signs the session out on
    // the server (the persistent sign-in stays, in the browser)
    // runner = StoreApiImpls.actions(session = { session }, …): the registry's invoker resolves the caller of
    // session.accessToken (the AuthenticationService's), as over HTTP, renewal included
    // (its locale and clock are the application's: the actions read the client's zone and the application's "now")
    // signOutUser(userId), signOutUserIfChanged() → launchNavigation { rootPresenter?.signOutIfChanged() }: the user's sessions were
    // ended (RemoteUserSessions asks every application, through hosting.forEachApplication); SessionQuery tells
    // whether this one still stands
}
```

A refused class fails the answer that draws it: the server logs the error naming the class (and the other one, for a repeated id), and that session's answers keep failing while the scope is on its screen, so the Store finds it at build time instead (`ScopeClassIdTest`).

`viewOf(scope)` creates a view the first time a scope that holds its scope is written: it registers it in the view map by instance id, installs its updater in the scope (`scope.setUpdater(view.updater)`) and marks it dirty for its first drawing. From then on each change of the scope marks it dirty, and it goes out in the next message. The browser's view (instance `:0`) is the top one; every other view is asked for by the view that holds its scope.

**Writing a scope is drawing it**, and that is where a scope that left is noticed. `RemoteViewImpl` does four things, all generic:

```kotlin
open class RemoteViewImpl<S : Scope>(classId: String, protected val app: RemoteViewHost, val scope: S,
                                    instanceId: Int = app.nextInstanceId()) {

    // 1. What the user typed (client → server): the scope's form fields that go with the next event (field(…));
    //    not open — the scope declares them
    suspend fun syncClientToServer(formData: Map<String, Any?>) {
        scope.sync(formData)
    }

    // 2. The event: runs the action the presenter bound with this code (an unknown code is the client's mistake:
    //    ClientInputException — the event is discarded, with no alert)
    open suspend fun submit(eventCode: Int, eventQtde: Int, formData: Map<String, Any?>) {
        scope.dispatch(eventCode, formData)
    }

    // 3. The scope as JSON — whole the first time, then a patch of what changed since the last write, or nothing
    //    (false) — with the ids of the views of the scopes inside it; the views it no longer refers to are released
    open fun writeScope(json: ExtensibleObjectOutput): Boolean {
        val at = Scope.stamp()
        val found = HashMap<String, MutableSet<RemoteViewImpl<*>>>()
        val written = scope.write(instanceId, json, writtenAt) { field, inner ->
            val child = app.viewOf(inner)
            child.holders += this
            found.getOrPut(field) { LinkedHashSet() } += child
            child.instanceId
        } ?: return false
        writtenAt = at
        // children, by field: the whole scope replaces them, a patch only those of the fields it wrote;
        // a child no field holds any more is dropped
        return true
    }

    // 4. Released when no view refers to it any more
    fun release() { /* clearUpdater, app.forgetView, app.removeView(instanceId), then its children */ }
}
```

Each view keeps the views its fields refer to, by field, as its writes left them (`children`) and those that refer to it (`holders`); one is **released only when no view holds it**: it takes its updater back (`scope.clearUpdater(updater)`, the same function), leaves the session's maps and the dirty set (`forgetView`), and its id is queued for the client (`removeView` → `releasedViews` in the next message); then the views it held are dropped in cascade. A view released while an earlier one was being written is skipped by the flush. When the session ends, `RemoteStoreApplication.release()` releases the browser's view and the cascade takes the rest. The presenters take no part. `RemoteViewReleaseTest` covers this.

The event codes live in the scope, which declares each event with how to read its values from the form data; the presenter binds a body to it ([ADR 0073](adr/0073-events-are-declared-by-the-scope.md)):

```kotlin
// ProductScope
val onOpenProducts = event(1)
val onAddToCart = eventOf(2, FormParam.asInt("p.quantity"))

// ProductPresenter
scope.onOpenProducts.bind { onOpenProducts() }
scope.onAddToCart.bind { onAddToCart(it) }
```

The login's values are the event's arguments: `LoginScope.onEnter = eventOf2(1, FormParam.asString("p.userName"), FormParam.ciphered("p.password"))`. The client ciphers the password with the session key (a form field marked secret); `FormParam.ciphered` has the application decipher it with `decipherClientValue`, which only the remote application implements (`RemoteStoreApplication`, with the session's `RemoteDataSecurity`), and the password reaches `onEnter(userName, password)` as an argument: no scope holds it. `onEnter` keeps the user name it receives in the scope, so a failed sign-in still shows what was typed.

The browser tab itself is a scope of the remote layer (`BrowserScope`: the alert and the root scope, sent as `contentViewId`), whose events (the alert's OK, the keep-alive, the start and the history's changes) `RemoteBrowserPresenter` binds like any presenter; the presentation knows nothing of it.

**Texts travel as keys** ([ADR 0021](adr/0021-ui-texts-in-one-catalog.md), [ADR 0022](adr/0022-remote-alerts-in-the-users-language.md)). A scope's `error` is a `ScopeError` and goes as `{"code": …, "message": {"key": …, "args": {…}}}` (left out when there is none), and the root's `errorMessage` is a `Message` and goes as `{"key": …, "args": {…}}`; each client translates it from the `:store-i18n` catalog in the browser's language (`navigator.language`). The browser's alert (`{"id": …, "args": […]}`) has two codes: -1, an unexpected error — from the host (`RemoteBrowserPresenter.alertUnexpectedError(logger, message, cause)`), its one argument the cause's message, which each client words in the user's language (`error.unexpectedWithCause`, or `error.unexpected` with none), what failed staying in the log; or, made by a bridge that stops, the whole text (the views tell them apart by whether the bridge stopped: `isStopped()` in TypeScript, `outdated` in Kotlin); and -2, an address that could not be reached (the Store's clients know it, `connection.uriNotReachable`; nothing in this host sends it). The Store's unexpected error does not use it: it goes in the root's scope, as in every technology — `errorMessage` (the text of its code for an action's failure, `apiError.*`; else `error.unexpected`, or `error.unexpectedWithCause` with its `cause`) and the count `errorSeq` —, and both clients show it as a toast over the screen, one per error ([ADR 0041](adr/0041-an-unexpected-error-is-a-counted-toast.md)). The texts the bridges show when they stop come from the application too (`outdatedMessage`, `takenOverMessage` and `insecureMessage` of `RemoteBridge` in Kotlin, and the same three options of `bridge.configure(…)` in TypeScript; English by default): the Store passes `connection.outdatedPage`, `connection.replacedPage` and `connection.insecurePage`.

The mapping between hexadecimal View IDs and views is fixed and shared between client and server; on the server, each is the `CLASS_ID` its scope declares:

| View | `CLASS_ID` | Client (TSX) | Server (Kotlin) | Events |
|------|---------|---------------|-------------------|--------|
| Browser | `7b32e816a191` | BrowserView.tsx | `RemoteViewImpl` (`BrowserScope`, actions bound by `RemoteBrowserPresenter`; instance `:0`) | 1 alert OK, 2 keep-alive, -1 start (`p.path`), -2 history changed (`p.path`) |
| Root | `f2d345c4a610` | RootView.tsx | `RemoteViewImpl` (`RootScope`) | |
| Login | `c677cda52d14` | LoginView.tsx | `RemoteViewImpl` (`LoginScope`; the password is an argument of its event, which the application deciphers) | 1 enter |
| Home | `473dbdd7a36a` | HomeView.tsx | `RemoteViewImpl` (`HomeScope`) | 1 exit (asks first: a confirmation), 2 open cart |
| Cart | `7eb485e5f843` | CartView.tsx | `RemoteViewImpl` (`CartScope`) | 1 buy, 3 open products |
| Cart row | `c8a1f0e2b7d4` | CartView.tsx (`CartItemView`) | `RemoteViewImpl` (`CartItemScope`) | 1 remove (asks first: a confirmation), 2 quantity (`p.quantity`) |
| Product | `48b693f67410` | ProductView.tsx | `RemoteViewImpl` (`ProductScope`) | 1 open products, 2 add to cart (`p.quantity`), 3 change the price (`p.price`; offered when `priceEditable`, checked again on the server; asks first: a confirmation) |
| Receipt | `e8d0bd8ae3bc` | ReceiptView.tsx | `RemoteViewImpl` (`ReceiptScope`) | 1 open products |
| ProductsPanel | `a1b2c3d4e5f6` | home/ProductsPanel.tsx | `RemoteViewImpl` (`ProductsPanelScope`) | 1 open product (`p.productId`) |
| PurchasesPanel | `b3c4d5e6f7a8` | home/PurchasesPanel.tsx | `RemoteViewImpl` (`PurchasesPanelScope`) | 1 open receipt (`p.purchaseId`), 2 page (`p.page`), 3 capacity (`p.capacity`) |
| Confirm | `5d1c8e3a9f27` | DialogViews.tsx (`ConfirmView`) | `RemoteViewImpl` (`ConfirmScope<Message>`; `ConfirmScope.CLASS_ID`) | 1 yes, 2 no (also Escape or a click outside) |
| Alert | `a84f2b6c03d9` | DialogViews.tsx (`AlertView`) | `RemoteViewImpl` (`AlertScope<Message>`; `AlertScope.CLASS_ID`) | 1 close (OK, Escape or a click outside) |

**The Store's views do not write these codes by hand** ([ADR 0086](adr/0086-the-remote-views-contract-is-generated-from-the-scopes.md)). `GenerateViewContract` (in `framework-codegen`, configured by the Store's `StoreCodegen`: `./gradlew :store-scripts:generateViewContract`) reads the scopes by reflection on the JVM (`DeclaredEvents` and `DeclaredProps`, in `framework-cube`'s `jvmMain`), with the KDoc of their sources, and writes for both React clients, one file per source file of scopes (`HomeScope` holds the Home and its two panels), a `XState` (the fields that go to the client, typed and documented) and a `XEmitter` (one call per event, with its form values and code, and the scope's `CLASS_ID`), for the TypeScript client also the ids alone, in a `CartScope.id.ts` beside it, for views that come on demand ([ADR 0205](adr/0205-the-contract-gives-each-scopes-id-apart-from-its-emitter.md)), and, for the Kotlin client, a hook `useXScope(props)` that gives both (`val (state, send) = useCartScope(props)`). An event the scope declares `silent` (the purchases panel's capacity, sent when the panel measures itself) goes by `submitSilent`, so the page is not busy for it. A field of a form (`field`, `liveField`; `DeclaredFields`) gets a writer named after it, after the events: `send.street(value)` keeps the value in the view's form data and in the client's copy of its scope (the bridges' `setField`), so a view binds the field directly (`value={scope.street}`, with no text of its own) and a value the host writes back that differs from what was typed is a change it draws; a live field's writer also submits its code silently. A field holds a text, a number, a boolean, an enum, a day, a moment or a time, which the client's state carries as the writer sends it; the generator refuses any other type, naming the field ([ADR 0152](adr/0152-a-form-field-is-one-declaration-of-the-scope.md), [ADR 0153](adr/0153-a-fields-writer-keeps-the-views-state-of-the-field.md)). A field's mark (`var cardError by markOf(::card)`, [ADR 0157](adr/0157-a-forms-checks-run-together-and-each-mark-is-declared-next-to-its-field.md)) is a prop of the state under its own name, documented as the mark of its field, with no writer. The Store's scopes declare none: their values are the events' own. The browser view is the exception: its scope (`BrowserScope`) is the remote layer's, and the contract holds the Store's scopes. An enum a scope carries (a field, a structure's field, a list's item, an event's value) is a type of the contract, with its constants and their KDoc: in TypeScript a `const` object and a type of one name (`AlertSeverity.ERROR`, or the literal `'ERROR'`), in Kotlin/JS an enum class read with `of(name)`; the wire carries the constant's name. The Kotlin/JS client reads a name it does not know as none; in TypeScript the type does not cover one, so a view guards it, as the alert dialog does with its default. A sender of an event takes the enum, or none when the event's type is nullable ([ADR 0149](adr/0149-a-scopes-enum-keeps-its-constants-in-the-view-contract.md)). A term of a list's order (`SortTerm`) goes out as `{"field": "NAME", "descending": true}` over the enum of its fields: in TypeScript `{ field: ProductSort; descending: boolean }`, in Kotlin/JS the framework's own `SortTerm<ProductSort>` over the generated enum, a term of a field the client does not know left out; a sender takes the terms and sends their names, comma-separated (`UNIT_PRICE:desc,NAME`), as `FormParam.asSort` reads them ([ADR 0151](adr/0151-a-lists-order-is-typed-terms-from-the-address-to-the-criteria.md)). A day, a moment and a time (`LocalDate`, `LocalDateTime`, `LocalTime`) go as ISO text and are typed on both sides: in TypeScript `IsoDate`, `IsoDateTime` and `IsoTime`, branded strings of a generated `iso.ts`, with `IsoDate.of(text)` to make one from an input's text (`null` for one that is no day); in Kotlin/JS `LocalDate?`, read by `RemoteScope.date(name)` (`dateTime`, `time`) and sent as `IsoText.of(day)`. The Store's purchases and receipt carry the purchase's day so, already in the client's zone: no view converts an instant ([ADR 0156](adr/0156-a-day-a-moment-and-a-time-travel-as-iso-text-typed-in-every-client.md)). The shape of a structure a scope carries is its data class's constructor (the public properties of a class that is not one, `Message`), and a test (`ViewContractTest`) checks both that the committed files are what the scopes are and that each structure's `writeJson` writes exactly those fields.

The products and purchases panels are segments of the Home's scope (no presenter of their own); their events go to the segment's view and run the events the segments declare, which the `HomePresenter` bound. Each cart row is a segment of the cart's scope with its own view, so changing a quantity repaints that row and the total (computed on the server), not the whole list.

The confirmations and alerts the presenters ask for (`StoreApplication.dialogs`, the framework's `Dialogs`) go in the root's `dialog` field, one at a time, so the root goes out with `dialogViewId`; both clients draw that view as a modal over the content. Their `title` and `message` are catalog messages (`{"key", "args"}`; without a title the client uses `dialog.confirmTitle`, or `dialog.alertTitleInfo|Success|Warning|Error` by the alert's `severity`, sent by its name and read as the contract's `AlertSeverity`), and their buttons are `dialog.no`, `dialog.yes` and `alert.ok`.

---

## Scope Synchronization

### Dirty Tracking

When a field of a scope changes, the scope calls its updater (the view's `update()`), and the view is marked "dirty" in its session (`RemoteApplicationSupport`). In the response, `app.commitComputedState()` runs first (every live presenter's, once per cycle), then only dirty views are serialized, each whole or as a patch of what changed since its previous write (each field change takes a tick of a clock shared by every scope, `Scope.stamp()`) — plus any view created while writing them (a scope sent for the first time), so a parent and its children go out in the same message:

```mermaid
graph TB
    P["scope field changed → view.update()"]
    P --> MD["app.markDirty(view)"]
    MD --> DM["dirtyViewMap stores view"]

    subgraph "In the response"
        CC["app.commitComputedState()"] --> IT["Iterates dirtyViewMap"]
        DM --> IT
        IT --> WS["writeScope(json) for each view<br/>(and the views it creates)"]
        WS --> CL["Removes from dirtyViewMap"]
    end
```

### Server Push

When a view is marked dirty outside the request/response cycle (for example, by an asynchronous operation), the registry pushes it over WebSocket on its next tick, every 50 ms (`RemoteApplicationRegistry.init(scheduler, cleanUp)`, started by the backend on its scheduler). While a request's events run, it is pushed at once instead, at most once every 16 ms; nothing is pushed while a navigation is under way ([ADR 0084](adr/0084-an-actions-progress-goes-at-once-with-the-address.md)):

```kotlin
override fun markDirty(view: RemoteViewImpl<*>) {
    if (view.released) return
    dirtyViewMap[view.instanceId] = view
    registry?.enqueueDirty(this)                  // pushed at the registry's next tick
    if (dispatching) registry?.flushSoon(this)    // or at once, while a request's events run
}
```

### View Garbage Collection

The client keeps a reference system for views (`ViewGarbageCollector`). A view the server lists in `releasedViews`, or leaves out of the `activeViews` after a reconnection, is dropped at once if it is not on screen, or as soon as it unmounts if it still is (`mount` is recorded when a view's binding mounts). A view that leaves the screen without being released stays: the server is the one authority on which views exist ([ADR 0089](adr/0089-the-host-says-which-views-exist.md)), and it may still send the view and show it again.

---

## Security

### Transport Layer

```mermaid
graph LR
    subgraph "Handshake (each connection)"
        A["Client: ephemeral ECDH P-256 pair"] --> B["clientKey in the first message"]
        B --> C["Server: its own pair, serverKey in the answer"]
        C --> F["Both: ECDH + HKDF-SHA256 = AES-256-GCM key"]
    end

    subgraph "Session"
        F --> G["Sensitive data encrypted<br/>with shared AES-GCM"]
    end
```

- **Transport**: TLS in production; the cipher below is a second layer for sensitive values, not a replacement. A page on plain HTTP has no Web Crypto: the bridges then make the same key with a pure JavaScript cryptography (`@noble/*`, [ADR 0075](adr/0075-a-page-on-plain-http-ciphers-with-pure-javascript.md)), which keeps the values from whoever only listens on the network, not from whoever can change the traffic — who can change the page's script itself — and authenticates no one
- **Session ID**: signed by the server with HMAC-SHA256 — prevents forging; it goes in the handshake, and the socket's address carries only its route
- **The upgrade**: refused with `403` for an `Origin` that is neither the host's own nor one the CORS settings allow, and, with `server.requireTls`, for a socket that did not come over TLS (the key agreement authenticates no one: TLS keeps an active attacker out)
- **Per client address**: a configurable share of live sessions and of session ids a minute (the WDC Store defaults to 50 and 60; the framework's default is no limit), and 10 s for a socket to send its handshake
- **Sensitive fields** (the password at login): AES-256-GCM with a key agreed per connection by ECDH P-256 and HKDF-SHA256 (salt = the session id, info `wdc-cube-remote/aes-256-gcm/v1`); each value carries a random IV of its own in front of it (`Base64(IV ‖ ciphertext and tag)`); forward secrecy — no long-lived key to leak
- **Navigation**: addresses signed by the server with HMAC-SHA256 (the `sign` parameter) to prevent parameter tampering

### Security Inherent to the Architecture

In the remote view, repository data **never travels directly to the client**. The presenter on the server decides exactly which fields to expose in its scope. This eliminates entire classes of vulnerabilities:

- There is no REST API exposed to the React client — no endpoint to attack
- There are no JWT tokens on the client — the API session's tokens stay with the presenters, in the server. The browser keeps only what the application puts in its client storage: in the Store, the persistent sign-in's token (in the secure view, ciphered at rest) and the cart
- Sensitive data never leaves the JVM — the presenter filters it before serializing

---

## Session Management and Lifecycle

```mermaid
stateDiagram-v2
    [*] --> Created: GET /index.html
    Created --> Connected: WebSocket opened
    Connected --> Active: Handshake
    Active --> Active: User events
    Active --> Disconnected: WebSocket closed
    Disconnected --> Connected: Reconnection (signed in)
    Disconnected --> [*]: release() when not signed in
```

- **Creation**: a tab with no session id asks for one (`GET /api/session/init`, a new id signed by the host); the application itself is made from the first message after the first handshake of a socket with that id (`RemoteApplicationRegistry.getOrCreate`; past `maxSessions` alive, none is made, and the socket closes with 4003, after the handshake's answer), and goes to the address the page is at, if the host signed it, with what the page keeps (`storage`), which that message brings. A message before any handshake makes none
- **Lifetime**: the registry's `sessionLifeSpan`, 3 minutes unless set (`RemoteApplicationSupport.DEFAULT_LIFE_SPAN`; the Store reads `server.sessionTtlSeconds`, and 0 keeps no session without its socket) — extended on every message, including the keep-alive event (every 15 s, and when the page comes back into view)
- **Reconnection**: if the WebSocket drops, the client reconnects and finds the same session (if it has not expired). The new socket takes the session over in one step, so the close of the old one, arriving late, does not take the new one from it; a connection becomes the session's with its handshake, which `RemoteDispatcher` runs and hands to the session, and a message of any other connection is not read (`RemoteApplicationSupport.receive`). The answer to the handshake of a session that already started carries every view again: what the host sent to the socket that dropped may never have arrived. It also carries the last request the host ran, and the client drops its queue up to there. The handshake says whether the page is a new one (`newPage`, an optional field of version 1): `true` until one of the page's handshakes is answered (no request goes before that), and the host then counts requests from the start — a reload keeps the session; `false` afterwards, even while the page has seen no request answered, so that the requests it sent on a socket that dropped are not run again. From a client that does not send the field, a handshake that saw no answer (`-1`) is a new page.
- **What a client gets wrong** (a message that is no message of the protocol, an event code no action handles, a form value that does not convert, a password that does not decipher) is discarded with a warning in the host's log: no alert, no error ([ADR 0026](adr/0026-what-a-remote-client-gets-wrong-is-discarded.md))
- **Cleanup**: a session whose WebSocket closes unauthenticated waits 30 s for its client (`RemoteApplicationSupport.GRACE_AFTER_DROP`: a network that drops for a moment costs the page neither its session nor its place on a full host), and then ends; an authenticated one lives on without a socket until its life runs out, unless the registry's life span is zero (`isImmediateRelease`), and then it waits the same 30 s. The same `RemoteApplicationRegistry.init(scheduler, cleanUp)` runs `removeExpireds()` every 30 seconds: an application past its life with no socket is released, one with a socket gets more life. Releasing it (`RemoteStoreApplication.release()`, which ends in `StoreApplication.release()`) signs out the session's own sign-in on the server; the persistent token stays in the browser, which opens a new session with it on the next visit ([ADR 0056](adr/0056-what-the-application-keeps-on-the-client.md), [ADR 0057](adr/0057-a-released-application-ends-its-session.md)).
- **Logout/Disconnection**: an unauthenticated session is released by the first cleanup 30 s after its WebSocket closed, unless its client connected again ([ADR 0070](adr/0070-the-live-views-after-a-reconnection-and-a-limit-to-the-sessions.md))
- **The user's sessions ended**: a remote view holds an API session like any client ([ADR 0046](adr/0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md)), and its actions are refused once the server ends it. When the user's password, roles or login change through the API, or the user is deleted, the host asks every remote view signed in as that user, on every instance, whether its session still stands (`RemoteUserSessions`, told by the authentication service; `RootPresenter.signOutIfChanged`, which runs `SessionQuery`): one whose session the server ended forgets the user and goes to the login with the notice that the session expired (run as an action of the application), and the browser gets it at the next flush; a page signed in after the change keeps its own session ([security-architecture.md](security-architecture.md))
- **Several instances**: a session lives in the memory of the instance that made it, so a tab's socket, and its reconnections, have to reach the same instance. The key that signs session ids is the one the host is given (`RemoteAppSecurity`, required, at least 32 bytes); the WDC Store's backend derives it from `security.jwt.secret`, so the page can come from any instance of the same configuration. The registry tells of each session it makes (`onCreated`) and lets go of one whose tab moved elsewhere (`releaseIdle`, only without a socket): with the instances' mesh, the WDC Store's backend uses both, so the instance a tab left frees its copy. See [running-several-instances.md](running-several-instances.md).

---

## Advantages of the Remote View

### 1. Zero Data Latency

The presenters run the server's actions in the same JVM (`LocalActionRunner`): the same actions a Compose client sends over HTTP, with no HTTP serialization, JSON parsing, or network round trip. An operation that in the Compose model requires:

```
Client → HTTP Request → GET /api/products → Action → Repository → DB → Response → HTTP Response → Client
```

In the React model is reduced to:

```
Presenter → Action → Repository → DB → Presenter
```

### 2. Minimal Attack Surface

- **No REST API exposed** to the client (the REST endpoints exist only for Compose clients)
- **No sensitive data on the client** — passwords, tokens, and payment data never reach the browser
- **No business logic on the client** — reverse engineering the logic is impossible
- **Server-side session** — no exposed JWT or authentication cookies

### 3. Ultra-Light Client

The React client contains only:
- Rendering components (TSX)
- WebSocket communication logic
- Encryption of sensitive fields

It does not contain: business validations, data access, complex state management, routes, or navigation logic.

### 4. Transactional Consistency

Because presenters and actions share the same JVM, the user's work never needs a transaction opened across the network: a command (the checkout) runs in one JDBC transaction on the server — as it does when a Compose client calls it over HTTP.

### 5. Instant Updates

Changes to the presentation logic take effect immediately on server deployment, with no need to update clients. The React client is cache-friendly and rarely changes.

### 6. Native Server Push

The bidirectional WebSocket lets the server send scope updates to the client without the client having to ask. This enables real-time notifications, dashboard updates, and synchronization across tabs/users.

---

## Ideal Use Cases

The remote view architecture is especially suited for:

| Use Case | Why |
|-------------|---------|
| **Corporate/internal applications** | Controlled network, critical security, sensitive data |
| **Administrative systems (back office)** | Many CRUD screens, complex logic, few concurrent users |
| **Financial applications** | Data never leaves the server, simplified auditing |
| **Systems with regulated data (LGPD/GDPR)** | Personal data stays on the server, client is stateless |
| **Real-time dashboards** | Server push over WebSocket is native |
| **Applications that require strong consistency** | JDBC transactions coordinated on the server |
| **Low-bandwidth environments** | Only the scopes JSON is transferred, not raw data |

### When NOT to use it

| Scenario | Reason |
|---------|--------|
| **Offline operation** | Requires a permanent WebSocket connection |
| **Massive scale (millions of users)** | Each session consumes server memory |
| **Native mobile apps** | Compose Multiplatform is a better fit |
| **Games or complex animations** | WebSocket latency may be noticeable |

---

## Complete Example: Login Flow

```mermaid
sequenceDiagram
    participant User as User
    participant React as React Client
    participant WS as WebSocket
    participant Disp as RemoteApplicationSupport (dispatch)
    participant LView as RemoteViewImpl (login)
    participant LPres as LoginPresenter
    participant URepo as AuthenticationServiceImpl (in process)
    participant Resp as RemoteApplicationSupport (respond)

    User->>React: Fills in user name and password and clicks Sign in

    Note over React: Encrypts password with AES-GCM

    React->>WS: event=c677cda52d14:1:1<br/>formData p.userName=admin<br/>p.password=AES(password)

    WS->>Disp: parses request JSON

    Disp->>LView: submit(eventCode=1, formData)
    LView->>LPres: scope.dispatch(1, formData) → onEnter(userName, app.decipherClientValue(AES))<br/>scope.userName = admin

    LPres->>URepo: app.session.signIn(admin, password)
    Note over URepo: SCRAM exchange in the same JVM<br/>no intermediate REST; the session it opens is the app's
    URepo-->>LPres: SignedIn (user, tokens)

    LPres->>LPres: app.startSession(signedIn.user, signedIn.persistentToken)
    LPres->>LPres: HomeKeys(app).flip()

    Note over LPres: Creates HomePresenter, whose panels are segments of HomeScope;<br/>once the navigation is accepted, the products load off the turn<br/>(a Delivery: actions.run(ProductListQuery()), an action run in process on Dispatchers.IO)<br/>and come in a later turn of their own

    Resp->>LPres: app.commitComputedState()
    Resp->>Resp: Collects dirty views

    Resp-->>WS: JSON with scopes of Root, Home,<br/>ProductsPanel, PurchasesPanel

    WS-->>React: uri=home?sign=… + pending=true + scopes=[...]
    React->>React: Pending: holds it<br/>(the login stays on screen, busy, for up to 1 s)

    Note over LPres: The products' answer, in a turn of its own:<br/>products.products = … marks ProductsPanel dirty<br/>(when it came before the response, it went in the response, without pending)
    WS-->>React: Server push: uri=home?sign=… + pending=false + scopes=[ProductsPanel]
    React->>React: Draws both, in order: updates browser history,<br/>renders the Home screen with its products

    User->>User: Sees the main screen with products
```

Note that throughout the flow:
1. The **password never travels in clear text** — it is encrypted with AES-GCM on the client and decrypted on the server
2. **Nothing goes over HTTP inside the server** — the sign-in's actions and the presenters' other actions run in `StoreApiImpls` (`LocalActionRunner`), in the same JVM as the presenter, for the user the app's session's access token names; the presentation still never reads a repository
3. The **client does not know how to navigate** — the server decides that the next screen is Home and sends the corresponding scopes
4. Only **views that changed** are included in the response (dirty tracking)
