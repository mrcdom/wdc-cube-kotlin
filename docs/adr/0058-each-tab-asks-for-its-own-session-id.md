# 0058. Each tab asks for its own session id

- **Date:** 2026-12-22
- **Status:** Accepted. Amends [0011](0011-remote-channel-security.md) (how the page gets its session id, and the cookie it no longer has); follows the Java framework (commit `217ce8f7`), with the differences named below. The taken-over code it names, `4002`, is `4004` since [0063](0063-one-wire-with-the-java-framework.md).

## Context

A remote client's session id is `<random>.<signature>`, signed by the host ([0011](0011-remote-channel-security.md)). It travels in the socket's path (`/dispatcher/<id>`), and the tab keeps it in its `sessionStorage`, so that a reload finds the same session.

The page got its id with the page itself. `IndexHtmlController` planted an `app_id` cookie on every `index.html` it served: a new id, with `path=/` and a life of ten seconds. Both bridges read the cookie once, removed it and kept the id in the tab. A cookie is one per origin, though, not one per tab. When two tabs load at the same instant, the second answer can overwrite the cookie before the first page reads it, so both pages read the same id. Both then open the same session: the second connection takes it over from the first ([0011](0011-remote-channel-security.md), close code `4002`), and the first tab stops with "This page was opened in another tab".

A tab that found no cookie at all made up an id of its own (`<random>.fake`). The host refuses an id it did not sign (`4001`), so that page reloaded once to fetch a new cookie.

The Java framework found the race and removed the cookie: each tab with no id asks the host for one.

## Decision

**The page carries no session id.** `IndexHtmlController` only keeps a remote client's page out of caches. It plants no cookie.

**A tab with no id asks the host for its own.** `SessionInitController` serves `GET /api/session/init`, at the root as the socket's route. Each call gets a new id signed by the host, as `{"appId": "…"}`, out of caches. Before a bridge opens the socket, it reads the id its tab keeps. A tab that holds none asks for one and keeps it in `sessionStorage`. The Kotlin bridge (`RemoteBridge.start`) and the TypeScript one (`ScopeCoordinator.onStart`) both wait for the id before they connect. The socket's address is read when each connection opens (`ReconnectController.url`), once the id is known. Each request waits at most 10 s for the answer. A host that does not answer, or answers with no id, is asked again: after 1 s, then twice as long each time, at most 30 s apart. Each failed attempt leaves a line in the browser's console.

**A page stopped before it has its id stays stopped.** A `stop` while the id is asked for leaves the page unstarted: when the id arrives, no socket opens and no history listener is installed. `connect` (the "reconnect now" of the browser's view) opens no socket before the tab has its id.

**A refused id still reloads the page once.** On `4001`, the bridge forgets the id it kept and reloads. The new page has no id, so it asks for another. A second refusal before any answer stops the page, as before.

**The load generator asks the same way.** `remote.stress`'s `VirtualClient` gets its id from `/api/session/init`, not from the cookie of `index.html`.

**The bridge's own keys stay out of the application's storage.** The bridge keeps the tab's id (`app_id`), and the mark of a reload for a refused session (`app_reloaded_for_session`), in `sessionStorage` outside any namespace. With an empty namespace (both bridges' default), a bridge took these keys for the application's session storage. It sent them to the host in `storage` ([0056](0056-what-the-application-keeps-on-the-client.md)), and the host could change or remove the tab's id. This was so since 0056, for every tab a host served, since each kept the cookie's id. Only the conformance runners' pages kept none, so their fixtures did not show it; with an id now kept in every tab, they did. Both bridges now leave these two keys out of the session storage, as they already leave out the secure view's (`sec.`):

- the TypeScript session storage (`SessionStorageClientStorage`) leaves them out of `all()`, and the bridge refuses them from the host;
- the Kotlin bridge leaves them out of what it sends and refuses them from the host.

The persistent storage is not touched: a key named `app_id` there is the application's. An application with an empty namespace that kept a session key of either name loses it.

The WDC Store's two clients give a namespace (`store.react:`, `store.react-kt:`), so they were not exposed.

**`universal-cookie` leaves the TypeScript bridge** (it was a peer dependency), the React bindings and the Store's React client. Without the cookie, no bridge uses a cookie at all.

## Consequences

- Two tabs that load at the same instant get one session each. A tab duplicated by the browser copies the `sessionStorage`, and with it the id. It still shares the session, as before, and the newer connection still takes it over (`4002`).
- A new tab makes one more request before its socket opens. A reload makes none: the tab keeps its id.
- A host that never answers the route leaves a new tab blank: the page keeps asking, and says so only in the browser's console. The socket's reconnection banner shows nothing yet, as no socket was opened. It is the case of a host or a proxy that does not serve the route (below).
- The route is public, and an id opens nothing by itself: the registry makes the session only when a socket with that id makes its handshake. The page used to make one for each load of `index.html` anyway.
- A page served under a context (`/remote-kotlin/`) asks at the root, as its socket connects there. A proxy that serves the clients must pass `/api/session/init` to the host, as it passes `/dispatcher/`.
- The route is under `/api`, as the actions are. It is not an action and is not in the OpenAPI document. An action of the application at `GET /session/{…}` would come first, since the actions' routes are registered before it in the Store.
- Breaking for a host built on `framework-cube-remote-backend-javalin`: `SessionInitController.configure` must be called, or no new tab gets an id. `IndexHtmlController` is an `object` now, not a class with a companion: Kotlin sources still compile, but compiled callers do not link. A TypeScript shell that installed `universal-cookie` only for the bridge can drop it.
- Tests:
  - `SessionInitControllerTest`: sixteen tabs that ask at the same instant get sixteen ids, each signed by the host;
  - `IndexHtmlControllerTest`: a client's page plants no cookie;
  - the conformance runners of both bridges: two tabs that start at once ask for their own ids and open their sockets with them. The runners answer `/api/session/init` themselves;
  - both bridges: the host can neither receive nor change the bridge's own keys in an empty namespace (`bridgeKeys.test.ts`, `ClientConformanceTest`);
  - the browser checks (`remote-two-tabs.spec.ts`): for each remote client, two tabs of one browser that load at once sign in, each with an id of its own.

### Differences from the Java framework

- **Capacity.** The Java route answers `503` when its registry is full (`maxInstances`); the bridge then asks again. The Kotlin registry has no limit on its sessions, so the route has none either.
- **Contexts.** The Java host serves the route at the root and under each client's context. The Kotlin bridges ask at the root, as their socket connects there, so the route is at the root only.
- **The bridge's own keys.** The Java bridge still takes them for the application's session storage in an empty namespace; this record keeps them out.
- **A session that could not be made.** The same Java commit closes with `1011` the socket of a session whose first navigation failed, and the client reconnects. That is another subject, not part of this decision.

## Alternatives considered

- **Keep the cookie, one per tab.** A cookie is shared by every tab of the origin. A name per load would need the page to know which name is its own, which is the id it does not have yet.
- **Put the id in the page.** The page would have to be rendered per request: today it is a static file, served as is.
- **Let the client make up the id and the host sign it at the handshake.** The id would no longer be the host's to give. A page could choose the id of a session it is not of, and wait for the host to accept it.
- **Limit the route.** An id opens nothing until a socket with it makes its handshake, and the page made an id on every load before. A limit on the route would protect nothing. If a limit were ever needed, it would go on the sessions or the sockets.
