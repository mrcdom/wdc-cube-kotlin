# framework-api-server

The server side of the actions declared with [`framework-api`](../br.com.wdc.kt.framework.api/README.md) (JVM): what each one does, for whom, and the one path every call takes, from the server's own process or over REST ([ADR 0045](../../../docs/adr/0045-an-action-is-a-rest-route-declared-in-a-contract-module.md)).

Published on Maven Central as `io.github.mrcdom.wdc.kt:framework-api-server` (from 0.6.0). Brings along `framework-api` and `framework-domain` (for the transaction service and the domain's exceptions). It has no web server: `ApiDispatcher` answers the requests a web server hands it, and [`framework-rest`](../br.com.wdc.kt.framework.rest/README.md) does that for Javalin.

| Type | What it is |
|---|---|
| `ApiCall<A, B>` | The server's side of an action, for one call: `suspend fun run(action: A): B`. **Every implementation is a class made for each call** ([ADR 0163](../../../docs/adr/0163-every-implementation-is-an-object-made-for-each-call.md)): its constructor takes the call's `ApiContext` and keeps what it makes of it in final fields (the caller, the repositories it reaches, read from their holders on first use), and its steps are its own functions over those fields. The object is made before the call's transaction and `run` runs in it; the constructor reads nothing (it cannot suspend), and one that refuses the call (no caller, a role it lacks) refuses it before any transaction opens. Nothing of the registry or the invoker keeps it after the call. |
| `ApiRegistry` | One implementation per contract, registered by its factory, `ApiCallFactory<A, B>` = `(ApiContext) -> ApiCall<A, B>`: the constructor, `register(ReceiptQuery, ::ReceiptQueryImpl)`, or a lambda that hands it what the registration holds, `registerOwnTransactions(SignIn, { SignInImpl(it, addressLimit) })`. `registerOwnTransactions` registers an implementation of a write that opens its own transactions, run inside none of the invoker's, because some of its work must stay even when it fails (a refused sign-in still counts the failure). It is made with the transactions of the module the implementations write to and the application's `ApiAuthenticator`, the one place a token becomes a caller: `ApiRegistry({ transactions }, authenticator)`. `register`, `registerOwnTransactions` and `requireExactly` answer the registry, so the calls chain. `requireExactly(declared)` starts it, and from then on it takes no more implementations; it fails at start if a declared contract has no implementation, an implementation is for one not declared, a contract is not sound, two take the same method and route, an `ApiAction.Reporting` and its contract's `reports` disagree, or a route is under `/tasks`, where the tasks are followed, naming each contract with its action (`DELETE /orders/{orderId} (OrderForget)`), and each pair at one route with both actions (the same contract listed twice is no pair). `invoker()` is what runs the implementations, made at the start; before it, `IllegalStateException` ([ADR 0186](../../../docs/adr/0186-the-registry-owns-the-invoker.md)). |
| `ApiAuthenticator` | `resolve(accessToken): SecurityContext?`: the user an access token is for (`framework-domain`'s `SecurityContext`: id, name, roles), or `null` for a token of no session. The invoker asks it for every call, from the process and over REST alike (`ApiInvoker.callerOf`); a failure to resolve leaves as an `ApiException`, `api.UNAVAILABLE` when the sessions are out of reach. |
| `ApiContext` | What an implementation gets besides the action: the `user` (a `SecurityContext`, from the session, never from the request; `null` for a public action), `requireUser()`, `requireRole(roles)`, the client's address (`null` in process), `header(name, value)` for the answer, and `progress(action)`, the `ProgressSink` an action that reports reports to (its `wanted` turns `false` once the caller no longer wants the answer; with nobody listening it drops every report; [ADR 0146](../../../docs/adr/0146-a-long-action-reports-how-far-it-got-to-its-caller.md)). An application that needs its own shape of the caller makes it from `user` (the Store's `requireUserId()`). |
| `ApiContext.requireRole(roles)` | Answers the user if they hold any of `roles`: none is `api.SESSION_EXPIRED` (401), one holding none of them is `api.FORBIDDEN` (403); an empty set is held by no one. A role is only a name: what it allows is what the actions that name it do ([ADR 0048](../../../docs/adr/0048-an-action-for-some-roles-declares-and-checks-them.md)). |
| `ApiInvoker` | Made by the registry when it starts (`registry.invoker()`; its constructor is internal). Does an action: the caller is whom the registry's `ApiAuthenticator` tells for the call's access token (`callerOf`; none, or a blank token, is no caller; any user it tells is one, one without an id included); one that is not public without a caller is `api.SESSION_EXPIRED`; a write (`POST`, `PUT`, `PATCH`, `DELETE`) runs in a `required` transaction of the registry's service, unless its implementation owns its transactions; a `GET` without one of its own; every failure leaves as an `ApiException`. The domain's exceptions become the `Api.Error` they mean, with the error's own text, never the exception's (`AccessDeniedException` `FORBIDDEN`, `UnauthenticatedException` `SESSION_EXPIRED`, `TooManyRequestsException` `TOO_MANY_REQUESTS` with `seconds`, `NotFoundException` `NOT_FOUND`); `InvalidRequestException` is `INVALID_INPUT` and keeps its detail, which says what to change. The data out of reach (`DatabaseOutage`) is `api.UNAVAILABLE`, logged as a warning; anything else is `api.INTERNAL`, logged, with no message for the client. So is an `ApiException` of an error the action does not declare, logged as the server's mistake ([ADR 0054](../../../docs/adr/0054-a-failure-the-action-does-not-declare-is-api-internal.md)) — `FORBIDDEN`, `NOT_FOUND` and `TOO_MANY_REQUESTS` included, which the action declares when its implementation answers them ([ADR 0065](../../../docs/adr/0065-the-actions-answer-and-record-alike-in-process-and-over-rest.md)). The invoker opens the only transaction of a write, and its service is required: no write runs outside a transaction because none was given. It answers the body, the headers the implementation added and the time it took. `locales` makes the language and the time zone of each call from what its client tells (`ApiLocales.DEFAULT` until it is given its own). |
| `ApiDispatcher` | The actions over HTTP, with no web server of its own: `dispatch(ApiRequest): ApiResponse` answers one request under the API's base, the route, the caller, the copies of a write, the tasks and every failure included ([below](#over-http-the-dispatcher)). `ApiDispatcher(registry, tasks = null)` answers the contracts of a registry that has started, through its invoker. `failureOf(ApiException)` is the answer of a failure, for a route beside the API. |
| `ApiRequest`, `ApiResponse` | What the web server hands the dispatcher (the method, the path under the base, the query, the headers, the body and the client's address) and what it sends back as it is (the status, the content type, the body and the headers). |
| `ApiTasks` | The tasks of the actions that report how far they got, followed under `/tasks/{task}`: `ApiTasks(scheduler, kept = 2.minutes, maxTasks = 10_000)`, given to the dispatcher. `close()` refuses new tasks and stops the running ones. |
| `OpenApiWriter`, `OpenApiDocument` | The OpenAPI document of the actions, made from their contracts ([below](#the-openapi-document)); `customize { document -> document.path(…) }` adds a route that is no action. |
| `DatabaseOutage` | `isOutage(e)`: whether a failure is the data out of reach — an `OfflineException`, or, among the causes and in an `SQLException`'s chain, a JDBC connection failure, SQL state class `08` (not PostgreSQL's `08P01`), a pool that timed out, or a server shutting down under the query (`57P01`–`57P03`). A socket refused outside a driver is not one. |
| `ImplementationChecks` | What a test checks of every implementation of a started registry at once ([ADR 0183](../../../docs/adr/0183-every-implementation-is-made-without-the-database.md)): `assertMadeWithoutTheDatabase(registry, everyRole) { databaseUses }` makes each with the contexts the invoker makes (a public action's with no user, any other's with a user with no roles and with one with every role of the application), and fails naming each that touched the database (`databaseUses` moved: the transactions begun and the connections asked for) or failed otherwise than by refusing; `madeWithTheDatabase` answers the lines |
| `LocalActionRunner` | An `ActionRunner` in the server's process, over the application's `ApiSession`, for the caller the invoker resolves from the session's access token at each call (a remote view's presenters hold one). An action that is not public refused as `api.SESSION_EXPIRED` asks the session to renew, once, and runs again for the caller of the new token, as `SessionTransport` does over REST ([ADR 0066](../../../docs/adr/0066-the-runner-renews-the-session.md)). The outcome is made by the contract, as over REST, with both times measured here. `throughCodecs = true` sends the action and the answer through the contract's codecs, so a test in process proves them too. Its parameters are `(invoker, session, throughCodecs, clientAddress, locale, clock)`, each after the invoker with a default. `run(action, progress)` hands the implementation the caller's sink, each report through its codec with `throughCodecs`. `locale` and `clock`, asked at each call, are the application's: its client's language and zone, and its "now" (`ApiContext.clock`; the server's when it gives none), so a test that fixes the application's day fixes its actions' ([ADR 0154](../../../docs/adr/0154-an-action-run-in-the-process-reads-the-applications-clock.md)). |

**The access rule lives in the implementation**: what it reads and writes is the caller's, never an id the request names; an action for some roles names them in its contract and checks them as its implementation is made, before it reads anything, so a caller who may not run it learns nothing about the data. The repositories under it answer whatever they are asked.

## Example

```kotlin
// the server: what each action does, for whom, an object for each call
class OrderQueryImpl(context: ApiContext, private val orders: Orders) : ApiCall<OrderQuery, Order> {
    private val customer = context.requireUser().userId

    override suspend fun run(action: OrderQuery): Order =
        orders.find(action.orderId)?.takeIf { it.customer == customer }
            ?: throw ApiException(OrderStructs.Error.NOT_FOUND)    // someone else's is one that does not exist
}

class PlaceOrderImpl(context: ApiContext, private val orders: Orders) : ApiCall<PlaceOrder, Long> {
    private val customer = context.requireUser().userId

    override suspend fun run(action: PlaceOrder): Long = orders.place(action.order, owner = customer)
}

// an action for some roles: the implementation checks them as it is made
class OrderCancelImpl(context: ApiContext, private val orders: Orders) : ApiCall<OrderCancel, Order> {
    init {
        context.requireRole(OrderCancel.ROLES)                   // api.FORBIDDEN before any lookup
    }

    override suspend fun run(action: OrderCancel): Order =
        orders.cancel(action.orderId) ?: throw ApiException(OrderStructs.Error.NOT_FOUND)
}

// a write runs in one transaction of this service; the authenticator is the one place a token becomes a caller
val registry = ApiRegistry({ transactions }, { token -> sessions.userOf(token) })
    .register(OrderQuery, { OrderQueryImpl(it, orders) })
    .register(PlaceOrder, { PlaceOrderImpl(it, orders) })
    .register(OrderCancel, { OrderCancelImpl(it, orders) })
registry.requireExactly(ORDER_CONTRACTS)

// inside the server: the same actions, in process, for the session's user
val actions: ActionRunner = LocalActionRunner(registry.invoker(), session = { session })

// over HTTP: each contract at its route under /api, the bearer token resolved by the same invoker; on Javalin, with
// framework-rest's JavalinApiRoutes.configure(config, "", registry, dispatcher)
val dispatcher = ApiDispatcher(registry)
val answer: ApiResponse = dispatcher.dispatch(request)

// the document of the same contracts
val json = OpenApiWriter(ORDER_CONTRACTS).apply { title = "Orders" }.toJson()
```

## Over HTTP: the dispatcher

`ApiDispatcher.dispatch(request)` answers a request under the API's base. The web server hands it the path under the base (`/orders/1`), and sends its answer as it is.

- **The route.** Each contract answers at its method and route; of two routes that match, the one with fewer variable segments (`/orders/mine` before `/orders/{orderId}`). A path no action has is 404 `api.NOT_FOUND`; one an action has under another method is 405 `api.METHOD_NOT_ALLOWED`, with the methods the path has in `Allow`, sorted. A path value that is not well percent-encoded is 400.
- **The action decides who may call it.** A `public` action reads no token: it runs for nobody, whatever the call carries, so a database out of reach while a token would be resolved does not fail it. Another's reads `Authorization: Bearer <token>` (the scheme in any case) and asks `invoker.callerOf`, so the token becomes a caller in one place, the registry's `ApiAuthenticator`, over HTTP and in process alike. Without a caller it is 401 `api.SESSION_EXPIRED`, before the request is read. Roles are the implementation's to check (`requireRole`, 403 `api.FORBIDDEN`).
- **Every write is carried out once per call, public or not**, but for one whose contract says `keepsAnswer = false` (one that gives credentials: a copy runs again). A write with `X-Request-Id` keeps the answer of a success (2xx) for two minutes, per owner, id, method, path and query (its names sorted, each name and value encoded again: `?a=1&b=2` and `?b=2&a=1` are one call; `?a=1%26b=2` is another): the same call again — an HTTP client sends a call again on its own when its connection drops before the answer — gets that answer, and one that arrives while the first runs waits for it, up to 30 seconds, then 409 `api.IN_PROGRESS`. The owner is the user and the `X-Client-Id` (`user:<id>/client:<c>`, or `user:<id>` without the header), or the `X-Client-Id` alone without a user (a public action's call), and never the address; without a user the body's digest is part of the call, so a kept answer goes back only to a copy of the same request. A write that failed is not kept, and a call without the id, or without an owner, runs as it comes. An `X-Request-Id` or an `X-Client-Id` longer than 64 characters is refused, 400. The answers are kept in the instance's memory, 20,000 at most.
- **The answer** is the body as JSON through the contract's codec, the bytes (`application/octet-stream`) when the answer is bytes, or `204` when there is none; with the headers the implementation added, `Server-Timing: action;dur=…` and `Cache-Control: no-store` unless the implementation said how it may be kept.
- **Every failure is an `ApiException`**, answered with its status and `{"code", "message", "params"}` (`ApiErrorBody`), `Cache-Control: no-store`, and `Retry-After` on a 429 that says its seconds: a value the contract cannot read is `api.INVALID_INPUT` (400); an exception that is no `ApiException` is translated as the invoker translates an action's (the data out of reach `api.UNAVAILABLE`, anything else `api.INTERNAL`, its detail only in the log). The client's `HttpActionRunner` gives it back as the same error.
- **A long action is followed as a task** ([ADR 0146](../../../docs/adr/0146-a-long-action-reports-how-far-it-got-to-its-caller.md)): with `ApiDispatcher(registry, ApiTasks(scheduler))`, a request to an action that reports (`ApiAction.Reporting`) with `Prefer: respond-async` is answered at once, `202`, with `Location: /tasks/<id>` (the web server puts the base before it), `Preference-Applied` and `{"task", "progress"}`. `GET /tasks/<id>` answers `202` with the last report while the action runs, then its own answer, kept for two minutes; `DELETE` tells the implementation it is no longer wanted, and drops a task already done; any other method is 405 with `Allow: DELETE, GET`. A task is its owner's: the user the token names and the `X-Client-Id`, the user alone without the header, or, for a public action, whose call reads no token, the `X-Client-Id` alone; a look reads the owner as the start did for that action. Another owner (another user with the same client id included), or a task no longer kept, is `404`; for an action that is not public, a token that no longer holds is `401`. A signed-in caller holds at most four tasks, counted by user whatever its client id (an anonymous one per client id), until each answer is read to the end, `429` past it; `ApiTasks` holds at most 10,000, and past it refuses a new task rather than drop an unread answer. The actions run on a virtual thread per task; the scheduler (the server's background one) only drops the tasks done, and `close()` refuses new tasks (`api.UNAVAILABLE`), stops the sweep, tells the tasks still running they are no longer wanted, cancels them and waits for them, five seconds at most. A request with no owner, or without the preference, is answered when the action is done; so is every request when no tasks are given.

## The OpenAPI document

`OpenApiWriter(contracts)` writes the document of the actions (`toJson()`, or `document()` to look into its tree): `title`, `version`, `description`, `license(name, url)`, `server` (the API's base, `/api` by default) and `tag(name, description)` (the described tags first, then the ones only the actions name). Each operation comes from its contract:

- the subject as the tag, the summary and description, `operationId` (the action's class name: `OrderQuery`), the path and query parameters with their types (a `queryList` as an exploded array), the body and the answer schemas — read from their types' fields, with `@ApiDoc`, and `required` listing, sorted, the fields marked `@JsonField(required = true)`; bytes as `string`/`binary`, no answer as `204`;
- a response per status with the codes it may answer: the declared ones, and only the common ones it may give — `api.INVALID_INPUT` when it reads a parameter or a body, `api.SESSION_EXPIRED` unless public, `api.IN_PROGRESS` (409) on a write that keeps its answer, `api.TOO_MANY_REQUESTS` on an action that may be a task, then `api.UNAVAILABLE` and `api.INTERNAL` — each status once, with the body `#/components/schemas/ApiErrorBody` (`OpenApiDocument.failure(description)`, which a route of the application may use too);
- a parameter's bounds (`atLeast`/`atMost`) as `minimum`/`maximum`, a list's count (`upTo`, `sortList`) as `maxItems`, and a type's `pattern` (a term of a list's order: `^(UNIT_PRICE|NAME)(:(asc|desc))?$`) as the item's `pattern`; a success says its `Server-Timing` header; a path variable is listed once;
- security per operation: a protected one names the bearer scheme, a public one says it needs none (`security: []`).

With `tasks` (on when any contract reports), each action that reports gets the `Prefer` header, a `202` with `Location`, `Preference-Applied` and the task's schema (`<Action>Task`), and `429`; and `GET`/`DELETE /tasks/{task}` (`TaskFollow`, `TaskStop`) come first, tagged `task` (described unless the application describes it): `202` with the task's schema while it runs (`anyOf` them when several actions report), `204` once a task is dropped, both with `Server-Timing: total;dur=…` (the web server's: the action has not answered), and `401` and `404`, with or without a token. `api.FORBIDDEN`, `api.NOT_FOUND` and `api.TOO_MANY_REQUESTS` from the implementation are declared by its action: undeclared, the invoker answers `api.INTERNAL`. The schema is the types'; the wire is the codecs': keep the codec's field names those of the type (a test that writes a value with the codec and compares the names with the schema's properties catches a mismatch).

A route that is no action (an image, a health check) goes in by a customizer, after the actions: `customize { document -> document.path("/logo/{size}", item); document.schema("Logo", schema) }`.

## Files

```
src/main/kotlin/br/com/wdc/framework/api/server/
├── ApiAuthenticator.kt   # ApiAuthenticator: the user an access token is for
├── ApiRegistry.kt        # ApiContext, ApiCall, ApiCallFactory, ApiRegistry
├── ApiInvoker.kt         # ApiInvoker: the caller, the transaction, the failures
├── ApiDispatcher.kt      # ApiDispatcher: the actions over HTTP, with no web server
├── ApiRequest.kt         # What the web server hands it
├── ApiResponse.kt        # What it sends back
├── RoutePattern.kt       # A contract's route, matched against a path
├── IdempotentWrites.kt   # The answers kept for the copies of a write
├── ApiTasks.kt           # The tasks of the actions that report how far they got
├── OpenApiWriter.kt      # OpenApiWriter, OpenApiDocument: the document from the contracts
├── OpenApiSchemas.kt     # The schemas of the structures, from their fields
├── OpenApiJson.kt        # The document as indented JSON
├── ApiLocales.kt         # The language, the time zone and the clock of each call
├── DatabaseOutage.kt     # The data out of reach, among the causes
├── ImplementationChecks.kt # Every implementation made without the database, for a test
└── LocalActionRunner.kt  # LocalActionRunner
src/testFixtures/kotlin/br/com/wdc/framework/api/server/
├── Customers.kt          # The tests' customers and their tokens: an ApiAuthenticator, and runnerFor
├── OrderStore.kt         # The orders, in memory: the tests' repository
├── PlaceOrderImpl.kt     # An implementation for each action of the contract,
├── OrderQueryImpl.kt     #   each a class made per call
├── OrdersQueryImpl.kt
├── OrderForgetImpl.kt
├── CatalogQueryImpl.kt
├── LogoQueryImpl.kt
├── StubImpls.kt          # Answering and Failing, registered in place of a real implementation
├── DirectTransactions.kt # A transaction service with no store behind it
├── Shop.kt               # The orders, the registry and the invoker, put together
└── ItemImport.kt         # An action that reports how far it got (its codec generated: kspTestFixtures)
src/test/kotlin/br/com/wdc/framework/api/server/
├── ApiInvokerTest.kt
├── ApiDispatcherTest.kt  # The dispatcher without a web server: the query and the body in a call, the ids, 404/405
├── IdempotentWritesTest.kt
├── OpenApiWriterTest.kt  # The header, the customizer, the schemas, the JSON
├── ActionProgressTest.kt # The reports in process, and the registry's checks of them
├── RequireRoleTest.kt    # requireRole: no user, none of the roles, any of them
├── ApiLocalesTest.kt
├── DatabaseOutageTest.kt
└── PerCallImplementationTest.kt  # An object per call: its context, made before its transaction, kept by nothing
```
