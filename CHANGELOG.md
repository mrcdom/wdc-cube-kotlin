# Changelog

The versions of the framework (`io.github.mrcdom.wdc.kt:*`, on Maven Central, and, from 0.5.0, the remote bridge's TypeScript packages on npm). Each version's detailed notes — every change, whether it breaks anything, and what to do — are in the [framework's README](fontes/br.com.wdc.kt.framework/README.md#using-as-a-dependency); this file is the summary. The WDC Store demo follows the framework's `main`; the starter uses the latest released version. Neither has versions of its own.

Released versions are immutable.

## [0.6.0] — not yet published

Breaking changes; see the [0.6.0 release notes](fontes/br.com.wdc.kt.framework/README.md#060-release-notes). 0.5.1 was never published: what it held comes with 0.6.0.

- `framework-api` and `framework-api-server` (new), `framework-rest`: actions — a use case declared once for the server and its clients, as a class with its REST contract (method, route, parameters, answer, errors coded `subject.NAME`), done by one implementation for the signed-in caller, run in process or over HTTP, each served at its own route under `/api` and described in the OpenAPI document from its contract; an outcome carries the call's times ([ADR 0043](docs/adr/0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md), [ADR 0045](docs/adr/0045-an-action-is-a-rest-route-declared-in-a-contract-module.md)). `@ApiDoc` moved from `framework-domain` to `framework-api` (`br.com.wdc.framework.api.doc`). `framework-rest`: `OperationDoc.requiresAuthentication`. `framework-api-server`: `ApiRegistry.on(contract, ownTransactions = true)`, for an implementation that opens its own transactions, and `LocalActionRunner` asks for the caller only for an action that is not public, answering a failure to find it out as the action's own ([ADR 0046](docs/adr/0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md)).
- `framework-rest`, `framework-persistence`, `framework-domain`: the repositories are no longer served over HTTP; a client reaches the data through actions only. Removed: the data policies, `RepositoryRpc`, the remote transactions (`/api/tx`, `X-Tx-Id`, the coordinator), `TransactionScope.suspend`/`resume`, and the JSON codecs of the entities and criteria (`ModelCodec`, `CriterionCodec`, `ProjectionCollectionCodec`, `EntityGraph`, `KeyedEntity`). `framework-rest` no longer brings `framework-persistence`.
- `framework-cube`: `Delivery` — a load runs off the turn of the actions, at most four at once, and its answer comes in a turn of its own: only the last start's, never to a released presenter, never from a failed navigation ([ADR 0050](docs/adr/0050-a-load-runs-off-the-turn-of-the-actions.md)).
- Remote protocol: the host says `"pending": true` while a load off the turn is on its way, and `false` once when the last is answered; both bridges hold a message that says it for up to a second and draw it whole; a load marked `Delivery.complementary()`, one that only completes the screen, is not counted, and the host sends `uri` only after it publishes the address again, as the Java one does ([ADR 0055](docs/adr/0055-a-load-the-screen-does-not-need-is-complementary.md)). `CubeApplication.deliveriesPending` and `deliveriesSettled()`, `RemoteApplicationSupport.deliveriesSettled()` ([ADR 0051](docs/adr/0051-a-remote-client-holds-a-navigation-until-its-loads-come.md)).
- `framework-commons`, `framework-cube`: `ClientStorage` replaces `SessionStorage` — an application has a session store and a persistent one (`CubeApplication.clientSessionStore()`, `clientPersistentStore()`, in memory by default), the persistent one with a `secure()` view ciphered at rest; per platform `BrowserClientStorage` (JS, wasmJs), `PreferencesClientStorage` (desktop), `AndroidKeystoreClientStorage` and `IosKeychainClientStorage` (renamed); `createSessionStorage()` and the old platform storages are gone ([ADR 0056](docs/adr/0056-what-the-application-keeps-on-the-client.md)).
- Remote protocol: a remote session keeps its client storage in the user's browser (`RemoteClientStorage`); the `storage` field carries it, ciphered with the connection's key — from the client in the first message after each handshake, from the host as changes. A session starts with that first message: the answer to its first handshake carries only the host's key and version. Both bridges take a storage namespace (`RemoteBridge(storageNamespace)`; `ScopeCoordinator(storageNamespace)`, `bridge.setStorageNamespace`) and send their storage after each handshake; the Kotlin bridge depends on `framework-commons` (ADR 0056).
- `framework-cube`: `Dialogs<M>`, `ConfirmScope<M>`, `AlertScope<M>` and `AlertSeverity` — confirmations and alerts, one at a time, the others waiting; the answer comes in a turn of its own to the presenter that asked; a navigation accepted, or the release of the presenter that asked, takes them away unanswered ([ADR 0052](docs/adr/0052-a-presenter-asks-and-tells-through-the-applications-dialogs.md)).
- `framework-domain`: `UnauthenticatedException` and `TooManyRequestsException` take an optional `cause`, so that an action's failure they come from stays readable (ADR 0053).
- `framework-api`, `framework-api-server`: a failure the action does not declare is `api.INTERNAL`, from the server and in the client; a failure without a code of no `Api.Error` status is `api.UNAVAILABLE` (502, 504) or `api.INTERNAL`, no longer an `IllegalStateException` (ADR 0054).
- `framework-cube-remote-backend`: an answer that could not be built or sent gives the client nothing — every view it held, the ones found while writing it included, goes in the next answer, and what it said of the loads on their way is said again.
- `framework-cube-remote-backend-javalin`, both bridges: each tab asks the host for its own session id (`GET /api/session/init`, `SessionInitController`) instead of reading the `app_id` cookie of the page, which two tabs that load at once could share; `universal-cookie` leaves the TypeScript bridge ([ADR 0058](docs/adr/0058-each-tab-asks-for-its-own-session-id.md)).
- Remote protocol: a session whose first navigation failed closes its socket with `1011` (`session_not_made`) instead of `4001` (also when it fails from an `IOException` of the server's own, or the application cannot be made, which closed nothing); both bridges connect again with the same id instead of reloading, and the wait grows while the session cannot be made (an answer to the handshake alone does not reset it). ADR 0060.
- Remote protocol version 2: a scope goes whole the first time its view writes it, and after that as a patch (`"~": true`) of the fields changed since; both bridges merge it. `Scope.stamp()`, `Scope.write(instanceId, json, since, viewIdOf)` and `Scope.Written`; `RemoteViewImpl.resend()`/`redraw()`. ADR 0061.
- `framework-cube`: `Scope.touch(property)` draws one field again with the value it holds; a remote client gets that field alone. The Store's scope structures (`ProductInfo`, `PurchaseInfo`, `ReceiptForm`, `ReceiptItem`) are equal by value, so a list loaded again with the same data is no change.
- `framework-cube-remote-backend`: `RemoteApplicationSupport` refuses a catalog of vids where two scopes share one, or one has the browser's.
- Remote protocol, one wire with the Java framework ([ADR 0063](docs/adr/0063-one-wire-with-the-java-framework.md)): a scope's view instance goes as `"#"` (was `"id"`, which a field of a scope could be); the close codes are Java's — `4002` for a client the host does not speak to (the host now closes its socket after `unsupported-protocol`), `4004` for a connection another one took the session from (was `4002`); a handshake whose `clientKey` the host cannot read closes with `4001`, and the key of the connection before is forgotten; the message a session is made from runs no events (its start event navigated a second time); the plain scopes of `RemoteClientStorage` refuse the reserved `sec.` keys; the address signature is checked in constant time; both bridges show the first address and the answer to a Back in place of the browser's entry (`replaceState`), any other as a new one, and the address the page is at as none. `WebSocketConnection.close(code, reason)`; the codes in `RemoteProtocol`.
- `framework-cube`: a navigation always walks the whole path of its place — `CubeApplication.navigate()`, `CubeNavigation` and its `step` are internal, and an application navigates with `flip`; `AbstractPresenter.isReleased` tells whether a navigation or the application let the presenter go (`Delivery` and `Dialogs` ask it); the commit puts the new map of presenters in place at once, then releases the ones left out ([ADR 0064](docs/adr/0064-a-navigation-walks-the-whole-path-and-the-presenters-change-at-once.md)).
- `framework-api`, `framework-api-server`, `framework-rest`: the actions answer and record alike in process and over REST ([ADR 0065](docs/adr/0065-the-actions-answer-and-record-alike-in-process-and-over-rest.md)) — the invoker alone opens the transaction (the route no longer does, so `ownTransactions` holds over REST); every write, public or not, is carried out once per call (`RestCall.once`, owner by `X-Client-Id`, never the address, and without a token the body too; `ActionContract.keepsAnswer = false` for a write that gives credentials); a common failure carries its code's text; an implementation answers `FORBIDDEN`, `NOT_FOUND` and `TOO_MANY_REQUESTS` only when its action declares them (`Api.Error.declaredByTheAction`); the database out of reach is `api.UNAVAILABLE` (`DatabaseOutage`, `ExceptionMapping.unavailable`); the OpenAPI description lists exactly each action's failures.
- `framework-api`, `framework-api-server`: the runner renews the session ([ADR 0066](docs/adr/0066-the-runner-renews-the-session.md)) — `ApiSession` (new) holds the access token and renews it; `HttpActionRunner` and `LocalActionRunner` take one and use its token for each call that is not public (over REST in `ApiCall.accessToken`; in process, `LocalActionRunner`'s caller function is given it) and, on `api.SESSION_EXPIRED`, renew once and run the action again.
- `framework-cube-remote-backend`, `framework-cube-remote-backend-javalin`: a remote host signs with the key it is given ([ADR 0069](docs/adr/0069-a-remote-host-signs-with-the-key-it-is-given.md)) — `RemoteAppSecurity(secret)` is a class with a required key of at least 32 bytes, held by `RemoteApplicationRegistry` and given to each `RemoteApplicationSupport` and to `SessionInitController`; `useKey` and the random key per process are removed.
- `framework-cube`: `ScopeError` — the error a scope shows is one field, its code and its message together; no error is `null` ([ADR 0049](docs/adr/0049-the-error-a-scope-shows-is-one-field.md)).
- `framework-api-server`: `ApiCaller` and `requireRole` — an action for some roles checks them first: no caller is `api.SESSION_EXPIRED`, none of the roles `api.FORBIDDEN`.
- Compiled with Kotlin 2.5.0: consumers on JS, WasmJS and iOS need 2.5.0 or newer. Dependencies: Javalin 7.3.0 (`framework-rest`, `framework-cube-remote-backend-javalin`).
- `framework-cube`: every presenter has a scope (`EmptyScope` when it shows nothing), bound to its application; a failed navigation is undone from its journal of the scope fields, without walking the places again ([ADR 0040](docs/adr/0040-a-failed-navigation-is-undone-not-walked-back.md)).
- `framework-cube`: what a failed navigation cannot undo waits for its commit: `CubeApplication.afterCommit`, `Scope.setSilently`, `keptField`, read-only copies of collections in fields, `CubeApplication.await` for an action that waits for the user, and `UndoProbe` for tests ([ADR 0042](docs/adr/0042-what-a-failed-navigation-cannot-undo-waits-for-its-commit.md)).
- `framework-jooq`, `framework-domain`: the SQL of a collection counts nothing; the repository says which collection must be asked with a limit (`RowCap.requireLimit`), and on PostgreSQL a collection's slice is cut in a derived table, read once ([ADR 0039](docs/adr/0039-a-repository-says-which-collection-needs-a-limit.md)).
- `framework-rest`: the whole request body is received before anything answers. A route that answered first left the body on its way, and the reset of the connection could take the answer with it.
- `framework-jooq`: a collection is no longer refused for the entity it is asked from. 0.5.0 took an entity met again in a projection for the same rows, and refused an entity that refers to itself, or one row asked with its siblings. What must not be asked, by the meaning of the relations, is refused by the repository a query starts from, in a projection check of its mapping (`JsonQueryBuilder.setProjectionCheck`) ([ADR 0038](docs/adr/0038-an-entity-met-again-is-not-the-same-rows.md)).
- Dependencies: jOOQ 3.21.10 (`framework-jooq`), bignum 0.4.0 (`framework-commons`).

## [0.5.0] — 2026-12-02

Ten modules. Breaking changes; see the [0.5.0 release notes](fontes/br.com.wdc.kt.framework/README.md#050-release-notes).

**The Cube** (`framework-cube`)

- The framework knows only scopes: `Scope` replaces `ViewState`, writes itself as JSON field by field and asks for the repaint when a field changes; `CubeView` is gone, presenters no longer create views (`ScopeSlot`), and each rendering technology owns and releases its own.
- Actions are guarded fields of the scope (`Action`, `ActionOf`, `ActionOf2`), bound once by the presenter and run one at a time per application. Segments — smaller scopes kept in a field of the owner's — replace child presenters. Computed state is committed from the application, once per paint cycle.
- Places form a tree declared by keys classes (`CubeTreePlace`, `CubeKeys`); the application takes part in every navigation as its root and resolves addresses by name. A navigation asked for during another one waits for it; one asked for while a failed navigation puts its presenters back no longer leaves the application waiting for itself, and the redirect limit is an `IllegalStateException` ([ADR 0029](docs/adr/0029-a-failed-navigation-ends-before-what-follows-it.md)).
- `CubeIntent` keeps non-ASCII parameters (it uses `QueryStringBuilder`/`QueryStringParser` again). `ClientInputException` names what a remote client sent and cannot be taken.

**Remote views** (new: `framework-cube-remote-backend`, `-backend-javalin`, `framework-cube-remote-bridge`, `-bridge-react`; on npm, `wdc-cube-remote-bridge` and `wdc-cube-remote-bridge-react`)

- Presenters on the server, views in a browser: the remote backend with its Javalin routes apart, and its client in Kotlin/JS and in TypeScript, each with React bindings apart.
- The channel agrees on a key per connection (ECDH P-256, AES-256-GCM, an IV per value) and signs with HMAC-SHA256, session ids apart from addresses; logs name a session by the start of its id. Secret form values are ciphered when they go out (`setFormField(..., secret = true)`; `cipher` is gone).
- The protocol is versioned (1, in the handshake) and specified, with conformance fixtures shared by hosts and clients. The handshake says whether the page is new (`newPage`), so a page that reconnects before any answer does not have its requests run again ([ADR 0032](docs/adr/0032-a-page-says-whether-it-is-new.md)).
- A request runs once, even when sent again after a reconnection; a reconnection keeps its session whatever the order its sockets open and close in. A session has one page: a connection another replaces is closed with code 4002, and its page stops and tells the user ([ADR 0028](docs/adr/0028-one-page-per-remote-session.md)); a refused session (4001) reloads the page once, not forever; a session on a closed connection expires.
- What a client gets wrong (a malformed message, an unknown event code, a value that does not convert or decipher) is discarded with a warning, not shown to the user; a `requestId` is a whole number from 0 to 2^53−1 ([ADR 0026](docs/adr/0026-what-a-remote-client-gets-wrong-is-discarded.md)).
- The texts the bridges show themselves (page out of date, session taken over) come from the application, so they can be in the user's language.
- For a host: the registry tells of the sessions it makes and releases one whose tab moved (`onCreated`, `releaseIdle`), tells how long each client message took (`onMessage`), and lists the live applications (`applications()`).

**Data access** (`framework-domain`, `framework-jooq`)

- Resource calls (`ResourceQuery`, `ResourceCreate`/`Save`/`Update`/`Delete`): one operation of the presentation on the data per class.
- What comes from the wire is checked, not guessed: a criterion that does not hold together is refused (400), and so is a slice number (`limit`, `offset`, `page`, `pageSize`) that is not a JSON integer, `null` included. A null operand means "has no value" (`IS NULL`). Alternative groups (`Criteria.anyOf`) exist on the server only.
- The row cap (`RowCap`, 1000) is part of the repository's contract, the same in process and through REST, and holds for the collections of a row ([ADR 0030](docs/adr/0030-the-row-cap-holds-for-collections.md)).
- `DataGuard` (jOOQ) refuses values no column can hold (also text too long, a number or a date out of range) and turns a constraint violation into `ConstraintViolationException` (400). `JsonQuery.insert` gives back the row as the database keeps it; on H2, an `insert` and the read of its stored row are one unit outside a transaction.
- New exceptions: `NotFoundException` (404) and `TooManyRequestsException` (429, with `Retry-After`) in the default exception map of `framework-rest`, and `UnauthenticatedException` for what a client makes of a 401.

**REST** (`framework-rest`)

- Data policies per role (rows, fields, masks, writes) are the API's authorization. A new row and its children come without their key (400); a collection asked by key only goes through the related policy; write-only fields are cleared in related rows too; with a policy, every route of an API with security asks for an authenticated caller. `RepositoryRpc`: `maxLimit`, `scope` guarding `update` as well, `beforeDelete`.
- A write is carried out once per call (`X-Request-Id`, `IdempotentWrites`): a call an HTTP client sends again gets the first one's answer — the same call being the same id, method and address ([ADR 0024](docs/adr/0024-a-call-is-carried-out-once.md), [0033](docs/adr/0033-the-same-call-is-the-same-id-method-and-address.md)).
- CORS of its own: same-origin requests pass, and an origin not allowed gets no CORS headers instead of a 400.

**Transactions** (`framework-persistence`, `framework-rest`)

- Remote transactions: requests with `X-Tx-Id` are participants, reads included; a failing participant dooms the transaction and its owner is told; an unknown one answers 410; the owner is user + client; abandoned ones are swept periodically.
- The client names the transaction it begins (`{"txId"}`), so a begin whose answer was lost is rolled back by its id. A user has one at a time, the other begins wait their turn (then 429); the times are short (idle 5 s, 30 s in all) and the cap leaves pool connections for the rest ([ADR 0025](docs/adr/0025-one-remote-transaction-per-user-at-a-time.md)).
- The status of a transaction is its recorded outcome at once, so a client in doubt about its commit asks ([ADR 0027](docs/adr/0027-the-outcome-of-a-remote-commit-is-asked-about.md)); an outer transaction is not swept when the one beside it ends; a connection whose transaction could be neither committed nor rolled back is aborted; after-commit tasks all run, whatever one of them throws.

**Commons** (`framework-commons`)

- `RSA` removed (textbook RSA, unsafe). The persistent session storages protect what they keep: the Keychain on iOS, AES-GCM under an Android Keystore key on Android.
- The JSON reader and writer refuse what is no JSON (content after the document, half of a surrogate pair, NaN, a `\u` escape that is not four hex digits, a raw control character in a string); `CoerceUtils` refuses a number that does not fit the type asked instead of cutting it; `Defer` runs every action even when one fails.

**All modules:** the public API is checked (Kotlin ABI validation) and documented (Dokka in the javadoc jars).

## [0.4.0] — 2026-11-15

`insert` by projection, with the complete bean back; `afterCommit` in transactions; in `framework-rest`, `Server-Timing`, cache and security headers, the Swagger UI page, a per-minute rate limit and new reads in `RestCall`; `isIn(empty)` filters by none. [Notes](fontes/br.com.wdc.kt.framework/README.md#040-release-notes).

## [0.3.0] — 2026-10-28

**`framework-rest`**: REST APIs over Javalin 7 — resource routes and per-entity RPC, pluggable security, exception map, per-request context and transaction, CORS, gzip, OpenAPI generated from the routes, a test server. `framework-domain`: `@ApiDoc`; `containing`/`startingWith` search literally. `framework-jooq`: criteria over several columns, `UUID` and `DATE` columns.

## [0.2.0] — 2026-10-06

`framework-domain`, `framework-persistence` and `framework-jooq`; compiled with Kotlin 2.3.

## [0.1.0] — 2026-10-05

`framework-commons` and `framework-cube`.

[0.6.0]: https://github.com/mrcdom/wdc-cube-kotlin/compare/v0.5.0...main
[0.5.0]: https://github.com/mrcdom/wdc-cube-kotlin/releases/tag/v0.5.0
[0.4.0]: https://github.com/mrcdom/wdc-cube-kotlin/releases/tag/v0.4.0
[0.3.0]: https://github.com/mrcdom/wdc-cube-kotlin/releases/tag/v0.3.0
[0.2.0]: https://github.com/mrcdom/wdc-cube-kotlin/releases/tag/v0.2.0
[0.1.0]: https://github.com/mrcdom/wdc-cube-kotlin/releases/tag/v0.1.0
