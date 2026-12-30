# 0045. An action is a REST route, declared in a contract module

- **Date:** 2026-12-19
- **Status:** Accepted; amends [0043](0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md) (how an action is declared, served and fails) and [0044](0044-the-store-calls-actions.md) (where the Store's actions live and what they are called); amended by [0047](0047-the-repositories-are-not-served-over-http.md): `ProductImageQuery` is gone; the images have a route of their own; amended by [0054](0054-a-failure-the-action-does-not-declare-is-api-internal.md): a code the action does not declare, and a failure without a code of no `Api.Error` status, are `api.INTERNAL` (or `api.UNAVAILABLE` for a gateway's 502 and 504); amended by [0065](0065-the-actions-answer-and-record-alike-in-process-and-over-rest.md): the route opens no transaction, every write is carried out once, and an operation lists exactly the failures it may answer; amended by [0079](0079-every-failure-of-the-api-has-a-code-and-the-document-says-which.md): every answer of the pipeline has a code too (409 is `api.IN_PROGRESS`), and a path no action has is `api.NOT_FOUND` or `api.METHOD_NOT_ALLOWED`; amended by [0163](0163-every-implementation-is-an-object-made-for-each-call.md): the call as it goes over the wire is `ActionCall`, no longer `ApiCall`; amended by [0174](0174-the-framework-serves-the-actions-and-no-rest-toolkit.md): the actions are dispatched by `ApiDispatcher` and served on Javalin by `JavalinApiRoutes`, and `RestApi` is gone

## Context

[0043](0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md) made each action a `POST` to `/api/action/<path>`, declared as a value (`Action.query`, `Action.command`) in `framework-domain`, with failures that carry a code of their own. [0044](0044-the-store-calls-actions.md) put the WDC Store's six actions in `:store-domain` and their handlers in `:store-persistence`.

A different shape for the same idea is better:

- An action is a REST route of its own, with a verb that says whether it writes (`GET /products/{productId}`, `POST /purchases`). A remote-procedure address is one more vocabulary for any HTTP client to learn. It also hides from caches, logs and the OpenAPI tools whether a call reads or writes.
- The contract lives in a module of its own, with no entities or repositories, which the client can depend on without seeing the server.
- An error has a code namespaced by its subject (`purchase.INVALID_ITEM`), next to a small set every action may answer (`api.SESSION_EXPIRED`, …).
- An action answers an `Outcome` that carries the times of the call.

This decision takes that shape, with no static hook (below). The sign-in through actions, an API session at every call and actions allowed by role are left for later changes.

## Decision

**An action is a value of its own type, with its contract as companion.** Each action is a class that implements `ApiAction<Outcome>`, such as `data class ProductQuery(val productId: Long)`. Its `Outcome` nests in it, next to the structures only it uses. Its companion object `Contract` extends `ActionContract<A, B, O>` and declares:
- the method (`HttpMethod`: `GET`, `POST`, `PUT`, `PATCH`, `DELETE`) and the route under the API's base, with `{variables}`;
- the subject, a summary and the errors it declares;
- whether it is `public`;
- its parameters: `path`, `query` and `queryList`, each with a `ParamType` (string, long, int, double, boolean), and a JSON `body`, with its codec and its type;
- the answer: a JSON codec, bytes, or none;
- how an action is written to an `ActionRequest` and read back, and how a reply becomes the outcome.

`validate()` checks a contract when the server checks its implementations (`requireExactly`, at startup) and before each call over HTTP:
- the route is well formed;
- its variables are exactly the path parameters;
- a `GET` has no body;
- no code is declared twice.

A parameter name declared twice fails when the contract is built.

**Framework modules.**
- `framework-api` (multiplatform) is what both sides share:
  - the contract, the errors and the timing;
  - the `JsonCodec`s;
  - the `ActionRunner`, and the `HttpActionRunner` over an `ActionTransport` (`send(ApiCall): ApiAnswer`);
  - `@ApiDoc`, moved from `framework-domain`.
- `framework-api-server` (JVM) is the server side:
  - the `ApiRegistry`, with one implementation per contract: `suspend ApiContext<P>.(A) -> B`, with the caller, the client's address and the headers to answer;
  - its `requireExactly`;
  - the `ApiInvoker`;
  - the `LocalActionRunner`.
- `framework-rest` serves the actions: `actions(invoker, contracts) { call -> caller }`. The old `action` package of `framework-domain` is gone.

**Errors.** An error is an `ApiError`: a subject, a name and a status. Its code is `subject.NAME`.
- Every action may answer the eight of `Api.Error` (subject `api`) without declaring them: `SESSION_EXPIRED` 401, `FORBIDDEN` 403, `INVALID_INPUT` 400, `NOT_FOUND` 404, `METHOD_NOT_ALLOWED` 405, `TOO_MANY_REQUESTS` 429, `UNAVAILABLE` 503 and `INTERNAL` 500.
- An action declares the errors a screen handles, by convention of its own subject (`product.NOT_FOUND`, `purchase.INVALID_ITEM`). Nothing checks that convention.
- A failure is an `ApiException`, with the error, a message and string `params`. Its body is `{code, message, params}`, and a 429 with `seconds` also goes out with `Retry-After`.
- The invoker turns every exception of the implementation into one, in process as over HTTP. A known exception of the domain becomes its `Api.Error`: offline, access denied, unauthenticated, too many requests, not found, invalid request. Anything else becomes `api.INTERNAL`: it is logged, and the client over HTTP gets only the generic message (in process, the original stays attached as the cause). An `ApiException` whose code the action does not declare is logged as a warning and sent as it is.
- The client reads an error back as the same `ApiException`, matched by its code against the contract's errors and `Api.Error`. A code the contract does not declare is the server breaking its contract: an `IllegalStateException`.
- What the REST pipeline itself answers, outside the action, has no code: a body too large, a repeated call id still running, the request's transaction failing at commit, a rate limit. When its status is one of `Api.Error`'s, the client reads it as that error, with `seconds` from `Retry-After` on a 429. Any other status (409, 413, …) is an `IllegalStateException`.
- Statuses 401 and 429 are now ordinary statuses of a coded error. [0043](0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md) kept declared failures off them, because a client renews its session on a 401 and waits on a 429. That still holds of the errors an action declares. `api.SESSION_EXPIRED` is 401 on purpose: the client renews its session once, as for any refused token.

**An outcome carries the times of the call.** `ApiTiming` holds:
- `server`: what the server took, from `Server-Timing: action;dur=…`, to the microsecond. When the `RestApi`'s own `Server-Timing` is on, the action's time is its `action` measurement, before `total`, to a tenth of a millisecond. A page on another origin reads it only if CORS exposes the header: the Store's backend does.
- `total`: the whole call, measured by the runner.

The `LocalActionRunner` fills both in process.

**Routes.** `actions(...)` mounts each contract at its method and route under `/api`. Routes with fewer variables go first, so `/products/prices` is not read as `/products/{productId}`. It refuses to start when the contracts are not exactly what the invoker implements, or when two share a method and route (whatever their variables are called). It does not check them against the API's other routes.
- Every action route is public to the API's pipeline, so its access rules never apply to an action: who may call one is the action's to decide. The route itself refuses an action that is not public without a caller, with `api.SESSION_EXPIRED` in the error body. A token, when one is sent, still names the caller; a refused one names nobody, and the action that needs a caller answers `api.SESSION_EXPIRED`.
- A write that is not public stays `transactional`, carried out once per `X-Request-Id` ([0024](0024-a-call-is-carried-out-once.md)). Until `/api/tx` goes, it also joins the caller's remote transaction, or is refused while one is open, as [0043](0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md) said. A public write runs as it comes.
- The OpenAPI operation of each action is still made from its contract. The tag is the subject, the `operationId` is the action's class name, and each status has its codes: the declared ones, and of `Api.Error` those any action may answer (`INVALID_INPUT`, `SESSION_EXPIRED` when it is not public, `TOO_MANY_REQUESTS`, `UNAVAILABLE`, `INTERNAL`). An action that is not public is described as needing the bearer token (`OperationDoc.requiresAuthentication`), although its route is public to the pipeline.

**The runner is still given to each application,** not reached through a static hook that finds the current HTTP call in a thread-local. The runner carries its caller instead: JS and Wasm have no thread-local, and a coroutine does not stay on one thread. So `RootPresenter.actions` stays a field: a `LocalActionRunner` for the session's user in the remote host, an `HttpActionRunner` in a client.

**The WDC Store.**
- `:store-api` (multiplatform) holds the contracts, by subject:
  - product: `ProductListQuery` (`GET /products?limit`, 1 to 1,000), `ProductQuery` (`GET /products/{productId}`, `product.NOT_FOUND`), `ProductPricesQuery` (`GET /products/prices?productId=…`) and `ProductImageQuery` (`GET /products/{productId}/image`, public, bytes, `product.NOT_FOUND` also for a product without an image), with `ProductStructs` (`ProductItem` and the error);
  - purchase: `PurchasesPageQuery` (`GET /purchases?page&pageSize`), `ReceiptQuery` (`GET /purchases/{purchaseId}/receipt`, `purchase.NOT_FOUND`) and `PurchaseCreate` (`POST /purchases`, a `Checkout` with its id, [0044](0044-the-store-calls-actions.md); `purchase.INVALID_ITEM`, `purchase.PRODUCT_NOT_FOUND`), with `PurchaseStructs` (the errors).
- `ProductImageQuery` is new; the clients still load images from `/api/repo/product/{id}/image` until it goes.
- `StoreApi.ALL` lists them.
- `:store-api-impl` (JVM) holds the implementations, with the rules [0044](0044-the-store-calls-actions.md) gave the handlers. A receipt that is not the caller's is `purchase.NOT_FOUND`, no longer an empty answer.
- The presentation turns the declared errors into its own exceptions, and `purchase.NOT_FOUND` of a receipt into no receipt, as before. It turns three common errors into the exceptions it already treats: `SESSION_EXPIRED`, `UNAVAILABLE` and `TOO_MANY_REQUESTS`.

**Left for later changes**, each its own:
- the sign-in through actions, with an API session in every presentation, and `/api/auth` going;
- the removal of `/api/repo` and `/api/tx`, with a check in the build that a contract module depends on nothing of the server's;
- actions allowed by role.

## Consequences

- An action reads like any REST API: the verb says whether it writes, the route names what it is about, and the OpenAPI tools, caches and logs see the same.
- `:store-api` does not see the entities, the repositories or the persistence. The presentation still depends on `:store-domain` until `/api/repo` goes and the build checks it.
- Every failure of an action reaches the presentation the same way, in process or over HTTP: an `ApiException` with a code. Before, an exception the server did not map arrived as it was thrown in process and as a 500 over HTTP ([0043](0043-the-presentation-calls-actions-the-repositories-stay-in-the-server.md)). Now it is `api.INTERNAL` on both paths, and its message stays in the server's log.
- Each action is a class with a contract and codecs written by hand: more code per action than a value with two codecs. In exchange, the route, the parameters and the errors are declared in one place, and checked when the contract is registered.
- The route of an action is part of its contract: changing it changes the API, as a renamed operation did before.
