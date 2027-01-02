# 0116. The API refuses what it cannot take, at its door

- **Date:** 2026-12-24
- **Status:** Accepted; amended by [0174](0174-the-framework-serves-the-actions-and-no-rest-toolkit.md): `RestCall` is gone; the image route refuses a `size` given twice itself; an entry is refused by `CorsSettings` when it is made, and the Store's backend names `server.cors`, by [ADR 0193](0193-cors-takes-its-settings-and-answers-the-preflight-first.md)

## Context

A review of 2026-12-24 found:

- An entry of the CORS origins (`server.cors.allowedHosts`, `CorsOptions.allowOrigins`) could carry a path, a query, a fragment or a user. The browser's `Origin` never has them, and only the scheme, host and port were compared: `https://x/admin` read as narrower than it was, and allowed the whole origin. A malformed entry was refused only when CORS was installed, after the backend had logged the origins it allowed, and the refusal did not name the key.
- `Vary: Origin` went out only on an answer to an allowed origin. The product image is cacheable (`no-cache` with an `ETag`): a shared cache could keep the copy asked without `Origin`, or by an origin not allowed, which has no `Access-Control-Allow-Origin`, and serve it to an allowed page, whose browser then blocks it.
- A query parameter of one value given more than once (`?limit=1&limit=2`) was read as its last value by an action, and as its first by a route's own `RestCall.query` (the product image's `size`), without a word.
- `Server-Timing` wrote each metric to a tenth of a millisecond, while the client reads the action's time to the microsecond.
- An `X-Request-Id` longer than 64 characters was refused only when the caller had an owner key; without one the write ran.
- The JWT secret from `application.toml` was kept as written, spaces around it included, while the generated `config/jwt.secret` is read trimmed.
- `LoginThrottle.check` and `failed` were used only by tests, and the digest of a long login was written twice (the throttle and the nonce).
- A list in the configuration took only `["a", "b"]` in double quotes.
- The refusal texts of the API (`api.INVALID_INPUT`) said the same things in several styles.

## Decision

- **A CORS entry is an origin**, `scheme://host[:port]` or a host alone (https); `*.` stands for subdomains, on https at its default port. Anything else stops the start, saying why (`Cors.refusalOf`); the Store's `CorsSettings` checks its entries when it reads them, naming `server.cors.allowedHosts`.
- **Every answer under CORS carries `Vary: Origin`** unless any origin may read it (`anyOrigin`), with or without `Origin` in the request, and also to the server's own origin or one not allowed. A deployed file served precompressed adds `Accept-Encoding` to it instead of replacing it.
- **A query parameter of one value given twice is refused**, 400 with `<name> takes one value, and got N`: by an action (`api.INVALID_INPUT`) and by `RestCall.query` and the readers built on it. A list parameter (`queries`) takes them all. An API call is a program's, which can be told it asked twice; an address in the browser is the user's, and `CubeIntent` keeps reading its first value (ADR 0107).
- `Server-Timing` writes every metric to the microsecond (`action;dur=12.345`).
- Where writes are deduplicated (`idempotentWrites`, on by default), an `X-Request-Id` longer than 64 is refused before the owner is read, whoever sends it, naming the header (`RestTransactions.requestHeader`).
- The configured JWT secret is trimmed before it is checked and used.
- `LoginThrottle` judges an attempt only by `attempt` (with `succeeded` and the clean-up, `evictExpired`); `check` and `failed` leave it. The nonce reuses its `storedName`.
- A list in the configuration may also be written `a, b`, and each item may be in single quotes.
- The Store's actions word their own refusals in one form: `The field '<name>' of <what> is required`, `limit from 1 to N`, `At most N products`, `page from 0, pageSize from 1 to N`. Over REST the contract's bounds are checked first and answer with the framework's text (`limit is at least 1: 0`); the actions' texts are what a caller in the process, or a value past no bound, gets. The repositories keep their own texts, which say the rule where it is enforced.

## Consequences

- A configuration with an entry that is not an origin no longer starts: it would have allowed more than it said.
- A JWT secret written between quotes with spaces around it is now that text without them: it signs with another key (the tokens, the remote session ids and the cluster's key change once, and instances must take the new version together), and one that reached the shortest length only with its spaces stops the start.
- A shared cache keeps one copy of an answer per `Origin`.
- A client that repeats a parameter of one value gets a 400 instead of a guess.
- `HttpOptionsTest` (`cors_anEntryThatIsNoOrigin_isRefusedAtTheStart_sayingWhy`, `cors_everyAnswerVariesByOrigin_unlessAnyOriginMayReadIt`), `CorsSettingsTest.anEntryThatIsNoOrigin_stopsTheStart_namingTheKey`, `ActionContractTest.aQueryParameterOfOneValue_givenTwice_isRefused_notGuessedAt`, `ServerTimingTest`, `RestTransactionsTest`, `AppConfigTest` and the `LoginThrottle` tests cover it. The trim of the secret and the actions' texts have no test of their own.
