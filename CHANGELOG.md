# Changelog

The versions of the framework (`io.github.mrcdom.wdc.kt:*`, on Maven Central, and from 0.5.0 the remote bridge's TypeScript packages on npm). Each version's detailed notes — every change, whether it breaks anything, and what to do — are in the [framework's README](fontes/br.com.wdc.kt.framework/README.md#using-as-a-dependency); this file is the summary. The WDC Store demo and the starter follow the framework's `main` and have no versions of their own.

Released versions are immutable.

## [0.5.0] — not yet published

Ten modules. Breaking changes; see the [0.5.0 release notes](fontes/br.com.wdc.kt.framework/README.md#050-release-notes).

- **`framework-cube`:** the framework knows only scopes (`Scope` replaces `ViewState`; `CubeView` is gone, and each rendering technology owns its views); actions are guarded fields of the scope, run one at a time per application; places in a tree declared by keys classes; navigation requested during another one waits for it.
- **New:** `framework-cube-remote-backend` and `-javalin` (presenters on the server, views in a browser), `framework-cube-remote-bridge` and `-react` (its Kotlin/JS client). The remote channel agrees on a key per connection (ECDH P-256, AES-256-GCM) and signs with HMAC-SHA256. The protocol is versioned (1, in the handshake) and specified, with conformance fixtures shared by hosts and clients. For several instances, the registry tells of the sessions it makes and releases one whose tab moved (`onCreated`, `releaseIdle`); for metrics, it tells how long each client message took (`onMessage`). Its TypeScript client goes to npm: `wdc-cube-remote-bridge` and `wdc-cube-remote-bridge-react`. A request runs once, even when sent again after a reconnection; secret form values are ciphered when they go out (`setFormField(..., secret = true)`; `cipher` is gone).
- **`framework-domain`:** resource calls (`ResourceQuery`, `ResourceCreate`/`Save`/`Update`/`Delete`); a criterion from the wire that does not hold together is refused (400), and so is a slice number (`limit`, `offset`, `page`, `pageSize`) that is not a JSON integer, `null` included.
- **`framework-rest`:** data policies per role (rows, fields, writes); CORS of its own (same-origin requests pass; an origin not allowed gets no CORS headers instead of 400).
- **`framework-persistence`:** remote transactions: a failing participant dooms it, unknown ones answer 410, owner = user + client, periodic cleanup. The client names the transaction it begins (`{"txId"}`), so a begin whose answer was lost is rolled back by its id; a user has one at a time, the other begins wait their turn (then 429); short times (idle 5 s, 30 s in all); the cap leaves pool connections for the rest.
- **`framework-rest`:** a write is carried out once per call (`X-Request-Id`, `IdempotentWrites`): a call an HTTP client sends again gets the first one's answer.
- **`framework-commons`:** `RSA` removed (textbook RSA, unsafe); the JSON reader and writer refuse what is no JSON (content after the document, half of a surrogate pair, NaN). A `\u` escape must be four hex digits and a control character inside a string must be escaped; `CoerceUtils` refuses a number that does not fit the type asked instead of cutting it; `Defer` runs every action even when one fails.
- **Repositories:** the row cap (`RowCap`, 1000) is part of the contract, the same in-process and through REST; `DataGuard` (jOOQ) refuses values no column can hold (also text too long, a number or a date out of range) and turns a constraint violation into `ConstraintViolationException` (400). On H2, an `insert` and the read of its stored row are one unit outside a transaction (a failed read left the row written).
- **`framework-cube`:** `CubeIntent` keeps non-ASCII parameters (it uses `QueryStringBuilder`/`QueryStringParser` again).
- **Data policies:** a new row and its children come without their key (400); a collection asked by key only goes through the related policy; with security off, write-only fields are cleared in related rows too; `RepositoryRpc.beforeDelete`.
- **Remote host:** what a client gets wrong (a malformed message, an unknown event code, a value that does not convert or decipher) is discarded with a warning, not shown to the user; a `requestId` is a whole number from 0 to 2^53−1; a reconnection keeps its session whatever the order its sockets open and close in.
- **After an adversarial review of the code:** a navigation asked for while a failed one puts its presenters back no longer leaves the application waiting for itself, and the redirect limit is an `IllegalStateException`; a remote transaction's status is its recorded outcome at once, an outer one is not swept when the one beside it ends, and a connection whose transaction could be neither committed nor rolled back is aborted; the row cap holds for the collections of a row, and a null operand means "has no value"; `RepositoryRpc` with a policy asks for an authenticated caller on every route of an API with security, a public path included; a remote session has one page (close code 4002), a session on a closed connection expires, and session ids are signed apart from addresses. ADRs 0027 to 0031.
- **Remote channel:** the handshake says whether the page is new (`newPage`, optional; version 1 still), so a page that reconnects before any answer does not have its requests run again. **`framework-rest`:** a write is the same call only with the same id, method and address (`IdempotentWrites.once` takes the call). ADRs 0032 and 0033. `RemoteApplicationRegistry.applications()` lists the live remote applications.
- **All:** the public API is checked (Kotlin ABI validation) and documented (Dokka in the javadoc jars).

## [0.4.0] — 2026-11-15

`insert` by projection, with the complete bean back; `afterCommit` in transactions; in `framework-rest`, `Server-Timing`, cache and security headers, the Swagger UI page, a per-minute rate limit and new reads in `RestCall`; `isIn(empty)` filters by none. [Notes](fontes/br.com.wdc.kt.framework/README.md#040-release-notes).

## [0.3.0] — 2026-10-28

**`framework-rest`**: REST APIs over Javalin 7 — resource routes and per-entity RPC, pluggable security, exception map, per-request context and transaction, CORS, gzip, OpenAPI generated from the routes, a test server. `framework-domain`: `@ApiDoc`; `containing`/`startingWith` search literally. `framework-jooq`: criteria over several columns, `UUID` and `DATE` columns.

## [0.2.0] — 2026-10-06

`framework-domain`, `framework-persistence` and `framework-jooq`; compiled with Kotlin 2.3.

## [0.1.0] — 2026-10-05

`framework-commons` and `framework-cube`.

[0.5.0]: https://github.com/mrcdom/wdc-cube-kotlin/compare/v0.4.0...main
[0.4.0]: https://github.com/mrcdom/wdc-cube-kotlin/releases/tag/v0.4.0
[0.3.0]: https://github.com/mrcdom/wdc-cube-kotlin/releases/tag/v0.3.0
[0.2.0]: https://github.com/mrcdom/wdc-cube-kotlin/releases/tag/v0.2.0
[0.1.0]: https://github.com/mrcdom/wdc-cube-kotlin/releases/tag/v0.1.0
