# framework-rest

REST APIs on **Javalin 7** (JVM, Java 21). It controls what goes out in the response, so that an API can keep a fixed contract: status, error body, nulls, dates and the response to callers without credentials.

Published on Maven Central as `io.github.mrcdom.wdc.kt:framework-rest`. Brings along `framework-api-server` (and, through it, `framework-api`, `framework-domain` and `framework-commons`), Javalin, Gson and kotlinx-coroutines. The transactions come from the application (`transactions { service }`), usually `framework-persistence`'s `TransactionServiceImpl`.

```kotlin
dependencies {
    implementation("io.github.mrcdom.wdc.kt:framework-rest:0.5.0")
}
```

What came with each version is in the framework's [release notes](../README.md#050-release-notes).

## Example

```kotlin
val roles = RoleRules("ROLE_")

val api = RestApi {
    json = GsonJsonMapper(JsonOptions.springDefaults())        // nulls present, ISO dates
    security {
        authenticator = BearerAuthenticator { token -> jwt.resolve(token) }   // the application validates the token
        unauthenticatedStatus = 403                            // Spring Security without an entry point answers 403
        protectUnmatched = true                                // anonymous gets 403 even on a nonexistent path
        permitAll("POST /auth/login", "GET /catalog/featured", "/swagger-ui/**")
    }
    errors {
        errorBody = { status, _, request -> mapOf("status" to status, "path" to request.path) }   // the /error body
        on<AccessDeniedException> { _, _ -> ErrorResponse(403, mapOf("message" to "Access denied.")) }
        on<UniqueException> { e, _ -> ErrorResponse(400, mapOf(e.field to e.message)) }
    }
    transactions { service = TransactionServiceImpl { dataSource } }
    cors { anyOrigin(); maxAge = 3600 }
    compression { mimeTypes += CompressionOptions.SPRING_MIME_TYPES }
    openApi { path = "/v3/api-docs"; title = "Orders" }
    before { request -> request[APP_VERSION] = request.header("X-App-Version") }

    group("/order", tags = listOf("Order")) {
        get("/{id}", rule = roles.hasAnyRole("ADMIN", "SELLER")) { call ->
            orders.find(call.pathLong("id")) ?: RestResponse.noContent()
        }
        post("/search", transactional = true) { call -> orders.search(call.body<SearchRequest>()) }
    }
}

api.createServer().start(8080)          // or api.install(config) inside the application's Javalin.create { … }
```

## Pipeline of each route

0. **The whole request body is received** before anything else, kept for the handler (`bodyBytes()`, `bodyText()`); one over `maxRequestSize` gets 413. A step that answers first — a route that does not read the body, a refused credential or path, a path with no route — would leave the rest of the body on its way: the server would then close the connection with data unread, which resets it, and the client could lose the very answer it was sent. The same holds for paths with no route under `handleUnmatched` or `protectUnmatched`. The body is read whole, so a handler cannot read it as a stream.
1. **`before` filters**, in registration order (all of them, or only those matching a pattern). They can store attributes in the context or refuse by throwing an exception.
2. **Authentication**: the `Authenticator` turns the credential into a `RestPrincipal`.
3. **Access rule**: the path's rule (public or `defaultRule`) combined with the route's.
4. **Handler**, inside the request transaction if the route is `transactional`.
5. **Response**: the returned value, or the exception map on failure.
6. **`after` filters**: always run, and receive the failure if there was one.

The `RequestContext` is current from the first step to the last, even inside coroutines on another dispatcher. The response, success or error, is serialized **inside** that context, so a JSON adapter that depends on the request (the client's time zone, for example) sees the context.

## Routes

`get`, `post`, `put`, `patch`, `delete` and `route(verb, …)` for any other verb. The path uses Javalin's format: `{x}` matches one segment, `<x>` matches several. The trailing slash is ignored. `group(prefix, rule, tags) { … }` groups routes and adds the group's rule and tags to each route's.

Options of each route: `rule` (access rule), `public` (no credential required), `transactional`, `hidden` (left out of OpenAPI) and `doc` (documentation).

The handler receives a `RestCall`:

| Reading | Methods |
|---|---|
| Path | `path`, `pathLong`, `pathInt`, `pathUuid` |
| Query (`null` if absent) | `query`, `queries`, `queryLong`, `queryInt`, `queryDouble`, `queryBoolean`, `queryEnum<T>`, `queryUuid`, `queryLocalDate`, `queryLocalDateTime` |
| Required query | `requiredQuery` and the typed `requiredQueryLong`, `requiredQueryInt`, `requiredQueryDouble`, `requiredQueryBoolean`, `requiredQueryEnum<T>`, `requiredQueryUuid`, `requiredQueryLocalDate`, `requiredQueryLocalDateTime` |
| Header | `header`, `requiredHeader`, `basicCredentials()` (user and password from `Authorization: Basic`, or `null`) |
| DTO body | `body<T>()` (requires a body), `bodyOrNull<T>()`; accepts an array at the root (`body<List<Item>>()`); `explicitNulls()` |
| Other | `bodyText`, `bodyBytes`, `principal`, `requirePrincipal<P>()`, `inTransaction { }`, `http` (Javalin's `Context`) |

A missing or malformed parameter throws `RequestParameterException`; an unreadable body throws `RequestBodyException`. Both answer 400.

`explicitNulls()` returns the top-level body fields that came with an explicit `null`. A DTO reads absent and null the same way; in a partial update, this is what separates "leave alone" (absent) from "clear" (null). It doesn't consume the body: `body<T>()` still works before or after.

`basicCredentials()` decodes the Base64 and then each part as a form (`%3A`, `+`), as OAuth sends `client_id` and `client_secret` (RFC 6749, 2.3.1). Only the first `:` separates, so the password may contain others. Without the header, with another scheme or with an invalid value, it returns `null`.

**The returned value is the response:**

| Value | Response |
|---|---|
| `Unit` or `null` | empty body, 200 (unless `call.status(…)`) |
| `RestResponse` | its status, headers, Content-Type and body: `ok`, `created`, `noContent`, `status` |
| `RawJson` | the JSON as is |
| `String` | `text/plain` |
| `ByteArray`, `InputStream` | `application/octet-stream` (other content type: `RestResponse(contentType = …)`) |
| any other value | JSON through the DTO mapper; `Boolean` goes out as `true` |

## JSON

DTOs go through the `GsonJsonMapper`, configured by `JsonOptions` (an action's input and answer go through its contract's codec instead, see [Actions](#actions)):

- **Nulls**: `nulls = INCLUDE` writes `"field": null` (like Jackson and Spring) and `nulls = OMIT` omits the field (like Gson). The `@JsonNulls(…)` annotation on a class or field overrides the global policy, and the field's overrides the class's.
- **Dates**: there is one formatter per type in `dates` (`localDate`, `localDateTime`, `instant`, `offsetDateTime`, `zonedDateTime`, `localTime` and `java.util.Date`). The default is Jackson's without timestamps (`2026-09-27T09:00:00`, with a fraction only when there are nanos). On reading, `LocalDateTime` also accepts `…Z` or an offset, which is converted to UTC. To change the format of a single field, use Gson's `@JsonAdapter`.
- **Free tuning**: `customize { builder -> … }` runs after the library's adapters, and what it registers wins.
- `JsonOptions.springDefaults()` reproduces Spring Boot without configuration.
- **Kotlin classes are read through the primary constructor**, not through Gson's field writing. A field absent from the JSON uses the parameter's default value; a nullable without a default becomes `null`; a non-nullable without a default (absent, or explicit `null`) refuses the body with 400. Validation in `init` applies. `val` fields are not written by reflection, which JDK 26 warns it will block. `@SerializedName` (with alternate names) and `@JsonAdapter` on the field apply (with `TypeAdapter` or `TypeAdapterFactory`; not `JsonSerializer`/`JsonDeserializer`); a `var` declared outside the constructor is written afterwards, and a `val` outside the constructor is ignored. A transient field parameter (`@Transient`) is not read from the JSON, as in Gson: the key, if present, is ignored, and it gets the default or `null`; without a default and not nullable, it is a declaration error (`JsonDeclarationException`, response 500, not 400). Enums, `object`s, records and non-Kotlin classes go through Gson.

## Errors

`errors { … }` configures the exception-to-response map. The lookup climbs from the exception's class to its superclasses and interfaces; a handler that returns `null` passes to the next level. An exception without a handler falls into `fallback` (500).

| Exception | Default status |
|---|---|
| `InvalidRequestException`, including `RequestParameterException`, `RequestBodyException` and `ConstraintViolationException` (the data refuses the change, from `framework-jooq`'s `DataGuard`) | 400 |
| `AuthenticationException` (no credential, or credential refused) | `unauthenticatedStatus` |
| `ApiException` (an action's failure, `framework-api`) | its `error.status`, with its own body `{"code", "message", "params"}` (not `errorBody`), and `Retry-After` on a 429 whose `params` have `seconds` |
| `AccessDeniedException` | 403 |
| `NotFoundException` | 404 |
| `TransactionConflictException` (the copy of a write still being carried out, or whose answer was not kept) | 409 (`api.IN_PROGRESS`) |
| `TooManyRequestsException` | 429, with `Retry-After` when it knows the wait |
| `RateLimitedException` (per-minute limit) | 429, with `Retry-After` |
| Javalin's `HttpResponseException` (`NotFoundResponse`…) | its status |
| The data out of reach (`DatabaseOutage.isOutage`: a database connection refused, lost or not given, anywhere among the causes), when no handler above took it | `unavailable`: 503, logged as a warning, without the stack |

The body of all of these but `ApiException` comes from `errorBody(status, message, request)`, which by default is the body of an action's failure, `{"code", "message"}`, with the `Api.Error` the status means (`Api.Error.ofStatus`: 400 `api.INVALID_INPUT`, 401 `api.SESSION_EXPIRED`, 404 `api.NOT_FOUND`, 405 `api.METHOD_NOT_ALLOWED`, 409 `api.IN_PROGRESS`, 429 `api.TOO_MANY_REQUESTS`, 503 `api.UNAVAILABLE`, anything else `api.INTERNAL`) and that error's text; a 400 keeps its detail, which says what to correct. Every failure a client of the actions meets has a code, the pipeline's too. A handler of the application for a class the failure is (`Exception`, say) takes the data out of reach too; `unavailable` changes what it answers. For paths without a route (404/405) to go through the map too, set `handleUnmatched = true`; without it, the body is Javalin's — but under the prefix of `actions(…)`, which answers its own (`api.NOT_FOUND`, or `api.METHOD_NOT_ALLOWED` for a route an action has under another method). A 405 says, in its `Allow` header, the methods the path has, in alphabetical order (`GET, POST`).

## Security

There is no JWT or login in the module. The application provides the `Authenticator` (`BearerAuthenticator { token -> … }` reads `Authorization: Bearer`) and a `RestPrincipal` with `id` and `roles`, which it reads back with `call.requirePrincipal<YourType>()` or `request.principalAs<YourType>()`.

| Spring Security | framework-rest |
|---|---|
| `requestMatchers("/x/**").permitAll()` | `permitAll("/x/**")`, `permitAll("POST /auth/login")` |
| `anyRequest().authenticated()` | `defaultRule = AccessRules.authenticated` (the default) |
| `@PreAuthorize("hasRole('ADMIN')")` | `rule = RoleRules("ROLE_").hasRole("ADMIN")`, which accepts `ADMIN` and `ROLE_ADMIN` |
| `hasAnyRole(…)`, SpEL over the principal or the parameters | `hasAnyRole(…)`, `AccessRules.principalOf<P> { … }`, `AccessRules.rule { request -> … }`, combined with `and` and `or` |
| `Http403ForbiddenEntryPoint` | `unauthenticatedStatus = 403` |
| authorization before routing | `protectUnmatched = true` |

- Without a credential on a route that requires one, the response is `unauthenticatedStatus` (401 by default). With a credential but no permission, the response is that of `AccessDeniedException` (403). The bodies of the two cases may differ.
- A refused credential on a public route is ignored and the request proceeds anonymously. `rejectInvalidCredentialsOnPublicRoutes = true` changes that.
- A rule that depends on the body or the database stays in the handler, which throws `AccessDeniedException`.

**Per-minute limit.** `rateLimit { key; perMinute; clock }` limits the requests of each caller. It is evaluated after authentication and before the access rule, and a request without a principal doesn't count. The window is fixed, per clock minute. Above the limit, `RateLimitedException`, which the default mapping answers with 429 and `Retry-After` (the seconds until the minute turns); an `on<RateLimitedException>` in `errors { }` changes the response. The count is kept in memory, per instance: with N instances, the effective limit is up to N times the configured one.

```kotlin
security {
    authenticator = …
    rateLimit {
        key = { p -> p.id }                                         // the default
        perMinute = { p -> (p as Partner).requestsPerMinute }       // null = no limit (the default)
    }
}
```

## Per-request context

`RequestContext.current()` works from any layer, even inside `withContext(Dispatchers.IO)`. It gives access to `method`, `path`, `header`, `queryParam`, `pathParam`, `principal` and typed attributes:

```kotlin
val TIMEZONE = RequestKey<ZoneId>("timezone")

before { request -> request[TIMEZONE] = request.header("X-Timezone")?.let(ZoneId::of) }

fun clientZone(): ZoneId = RequestContext.currentOrNull()?.get(TIMEZONE) ?: ZoneOffset.UTC
```

To carry the context into a coroutine launched outside the pipeline, use `request.asContextElement()`.

## Transactions

`transactions { service = … }`. On a `transactional = true` route, everything the handler writes is committed together, or nothing is: one transaction per request (`TransactionService.required`); without a service, the handler runs directly.

**A write is carried out once per call.** A `transactional` route, and any handler that runs its work in `call.once { … }`, keeps the answer of a write that succeeded, per caller (`ownerKey`), `X-Request-Id` (`requestHeader`), method and address, for two minutes (`IdempotentWrites`): the same call again — an HTTP client sends a call again on its own when its connection drops before the response — gets that answer, and one that arrives while the first runs waits for it (up to 30 seconds, then 409, `api.IN_PROGRESS`). The caller is `user:<principal.id>/client:<X-Client-Id>` (or `user:<principal.id>` without the header), or `client:<X-Client-Id>` without a principal (configurable in `ownerKey`). The address is the one the client sent — the request's path, not the route's pattern, with the query, its names sorted and each name and value encoded again (`?a=1&b=2` and `?b=2&a=1` are one call; `?a=1%26b=2` is another): the same id on another method, path or query is another call, and is carried out. A write that failed is not kept, and a call without the header or without an owner key runs as it comes; an id longer than 64 characters is refused (400), and so is an `X-Client-Id` longer than 64 (`Api.CLIENT_ID_MAX_LENGTH`). The answers are kept in the instance's memory (20 000 at most). What is kept is the value the handler returned (a stream cannot be given twice: its copy gets 409). `idempotentWrites = null` turns it off. `serviceSource` is queried on each request, for those who keep the service in a holder.

## CORS, compression and body limit

- `cors { anyOrigin() | allowOrigins(…); allowCredentials; reflectClientOrigin; maxAge; allowMethods; exposedHeaders }` answers the preflight before the routes and security, with 204 and the methods the server takes (`allowMethods`, by default `GET, POST, PUT, PATCH, DELETE, OPTIONS`), not the one the browser asked for. A preflight carries `Access-Control-Max-Age`: `maxAge` seconds, 600 unless set (negative: not sent). An origin without a scheme means `https://`; `*.example.com` allows the subdomains, on `https` with no port written only; the port is part of the origin. An entry is an origin, `scheme://host[:port]`: one with a path, a query, a fragment or a user, or a wildcard otherwise, is refused when CORS is installed, saying why (`Cors.refusalOf`, which a configuration can call as it reads its entries). Every answer carries `Vary: Origin`, unless `anyOrigin()`: a shared cache keeps one copy per origin, the one asked without `Origin` included. A request from the server's own origin (the `Origin` matches the `Host`) is not a CORS request and passes untouched; one from an origin not allowed is answered without the CORS headers (the browser hides the answer from the page), not refused. `anyOrigin()` with `allowCredentials` is a configuration error: use `reflectClientOrigin`.
- `Cors.install(config) { … }` does the same on a Javalin server without a `RestApi` (pages, WebSocket hosts).
- `compression { gzipLevel; minSize; mimeTypes }` uses gzip. The default `minSize` is 2 KB, as in Spring Boot.
- `maxRequestSize = bytes`: a larger body gets 413.

## Server-Timing

`serverTiming()` turns on the `Server-Timing` header, which DevTools shows in the Timing tab; off if not called. Every request that goes through the library carries `total` (authentication, rule, handler, commit and serialization), also on error responses and on the 404/405 it handles. The route adds its own measurements, which go out before `total`, in registration order:

```kotlin
serverTiming { names = false }   // names = true adds desc="…"; in production, don't expose internal names
post("/order") { call -> call.timed("action", "CreateOrderAction") { createOrder(call.body()) } }
// Server-Timing: action;dur=12.345, total;dur=15.802
```

`call.timing(name, nanos, desc)` records an already measured duration; it is a plain function, which the route can pass along (`call::timing`). With `cors { … }`, `Server-Timing` enters the `exposedHeaders` on its own.

## Cache and security headers

`securityHeaders()` puts headers on every response that goes through the library: success, mapped error, refusal by authentication or rule, the 404/405 it handles (`handleUnmatched` or `protectUnmatched`), the OpenAPI document and the CORS preflight. It is off if not called.

- **Cache** (`noCache = true`): `Cache-Control: no-store`, only when the route didn't set its own `Cache-Control`. A route that wants caching writes its own.
- **Security** (`headers`, always, overriding any value the route set): `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY` and `Referrer-Policy: no-referrer`. The map accepts replacing, adding and removing.

```kotlin
securityHeaders {
    headers["X-Frame-Options"] = "SAMEORIGIN"                  // a page of the same origin may frame it
    headers["Strict-Transport-Security"] = "max-age=31536000"  // not there by default: behind a TLS proxy the request arrives over HTTP
}
```

## OpenAPI

`openApi { path; title; version; description; basePath; tag(…); schemas; parameters; securityScheme; raw }`. The document comes from the registered routes: verb, path, path parameters (each once) and the security of each operation (one that needs a credential lists the scheme, a public one lists none; there is no document-wide `security`). With `basePath = "/api"`, the document's server is `/api` and each path under it is written without it (`/products`); a path outside it says its own server (`/`). DTO schemas are generated by reflection, with the names Gson uses. Each route adds what it has in `doc = { summary = …; query("page", Int::class.java); accepts<Req>(); returns<Resp>(200); response(404); raw(mapOf(…)) }`, and `raw` overrides what was generated. The document is served at `path`, and also available in `api.openApiJson`.

`openApi { ui { } }` serves the Swagger UI page from the official webjar on the classpath, without a CDN. The webjar doesn't come with the library: whoever turns the page on declares it (`runtimeOnly("org.webjars:swagger-ui:5.34.1")`, or another 5.x version). The version is read from the webjar itself, and without it building the `RestApi` fails.

```kotlin
openApi {
    title = "Orders"
    ui {
        path = "/swagger-ui"                               // the default
        document("/partner/openapi.json", "Partner API")   // another document: another RestApi's, a static file
        primary = "Orders"                                 // the one opened when there are several; default, the first
    }
}
```

`GET /swagger-ui.html` redirects (302) to `/swagger-ui/index.html`, which is the page: with one document, just it; with several, the selector at the top. `includeOwn = false` removes the API's own document from the list. Of the webjar's files, only those the page loads are served (`swagger-ui.css`, `swagger-ui-bundle.js`, `swagger-ui-standalone-preset.js`, `favicon-32x32.png`), with `Cache-Control: public, max-age=86400`; the rest is 404. The routes are public and left out of the document.

## Actions

`actions(invoker, contracts, prefix = "/api")` serves the actions of [`framework-api`](../br.com.wdc.kt.framework.api/README.md): each contract at its own method and route under `prefix` (`GET /api/orders/{orderId}`, `POST /api/orders`), the action read from the path, the query and the body through its contract. What the action does is the `ApiInvoker`'s ([`framework-api-server`](../br.com.wdc.kt.framework.api.server/README.md)) — the same the server's own presenters call through a `LocalActionRunner` —, for the caller the invoker resolves from the bearer token. `ApiBearerAuthenticator(invoker)` is the pipeline's `Authenticator` for it: it reads `Authorization: Bearer` and asks `invoker.callerOf`, so the token becomes a caller in one place, the registry's `ApiAuthenticator`, over REST and in process alike; its principal, `ApiPrincipal`, holds the user (`id` is the user's id, empty for a user without one; `roles` are the user's), and the per-minute limit and the tasks read it. An `actions(…)` route behind another authenticator fails the call (`api.INTERNAL`).

```kotlin
val api = RestApi {
    security { authenticator = ApiBearerAuthenticator(invoker) }   // the registry's ApiAuthenticator resolves the token
    transactions { service = transactionService }
    serverTiming()
    openApi { title = "Orders" }
    actions(invoker, ORDER_CONTRACTS)
}
```

- **The action decides who may call it, not the route.** Every action route is public to the API's pipeline. A `public` action's reads no token: it runs for nobody, whatever the call carries. Another's reads the token when one is sent, and the route refuses it without a caller (`api.SESSION_EXPIRED`, 401), before it reads the request. Roles are the implementation's to check, not the route's: one for some roles calls `requireRole(roles)` of [`framework-api-server`](../br.com.wdc.kt.framework.api.server/README.md) first (`api.FORBIDDEN`, 403), over the roles of the user (`ApiContext.user`). `actions(…)` fails at once when the contracts are not exactly what the invoker does, when one is not sound (`ActionContract.validate`), or when two take the same method and route.
- **Fixed segments win**: the routes go in by how few variables they have, so `/orders/mine` is matched before `/orders/{orderId}`.
- **Every write is carried out once per call, public or not** (`X-Request-Id`, through `call.once`, see [Transactions](#transactions)), but for one whose contract says `keepsAnswer = false` (one that gives credentials: a copy runs again): the copies are told apart by the owner key, which is the user and the `X-Client-Id`, or the `X-Client-Id` alone without a user (a public action's call reads no token), and never the address; without a user the body's digest is part of the call, so a kept answer goes back only to a copy of the same request. **The route opens no transaction:** the invoker is the only one that does, so an action with `ownTransactions` runs with none, over REST as in process.
- **The answer** is the body as JSON through the contract's codec, the bytes (`application/octet-stream`) when the answer is bytes, or `204` when there is none (or the body is `null`); with the headers the implementation added and `Server-Timing: action;dur=…`. With `serverTiming()` on, the action's time is its `action` measurement, before `total`.
- **Every failure is an `ApiException`**, answered with its status and `{"code", "message", "params"}` (see [Errors](#errors)): a value the contract cannot read is `api.INVALID_INPUT` (400); an exception the implementation does not map is `api.INTERNAL` (500), its detail only in the log. The client's `HttpActionRunner` gives it back as the same error.
- **A long action is followed as a task** ([ADR 0146](../../../docs/adr/0146-a-long-action-reports-how-far-it-got-to-its-caller.md)): with `actions(invoker, contracts, prefix, tasks = ApiTasks(scheduler))`, a request to an action that reports (`ApiAction.Reporting`) with `Prefer: respond-async` is answered at once, `202`, with `Location: <prefix>/tasks/<id>`, `Preference-Applied` and `{"task", "progress"}`. `GET <prefix>/tasks/<id>` answers `202` with the last report while the action runs, then its own answer, kept for two minutes; `DELETE` tells the implementation it is no longer wanted, and drops a task already done. A task is its owner's: the user the token names and the `X-Client-Id`, the user alone without the header, or, for a public action, whose call reads no token, the `X-Client-Id` alone; a look reads the owner as the start did for that action. Another owner (another user with the same client id included), or a task no longer kept, is `404`; for an action that is not public, a token that no longer holds is `401`. A signed-in caller holds at most four tasks, counted by user whatever its client id (an anonymous one per client id), until each answer is read to the end, `429` past it; `ApiTasks` holds at most 10,000, and past it refuses a new task rather than drop an unread answer. A look at the caller's own task does not count in the per-minute limit; a look at any other id does. The actions run on a virtual thread per task; the scheduler (the server's background one) only drops the tasks done, and `close()` refuses new tasks (`api.UNAVAILABLE`), stops the sweep, tells the tasks still running they are no longer wanted, cancels them and waits for them, five seconds at most. A request with no owner, or without the preference, is answered when the action is done; so is every request when no tasks are given. The document then gets the `Prefer` header, a `202` with `Location`, `Preference-Applied` and the task's schema (`<Action>Task`), and `429` on each action that reports, and `GET`/`DELETE /tasks/{task}` (`TaskFollow`, `TaskStop`), with the security of the actions they follow; `TaskFollow` also answers their success and failures.
- **The OpenAPI description comes from the contract**: the subject as the tag, the summary and description, `operationId` (the action's class name: `OrderQuery`), the path and query parameters with their types (a `queryList` as an exploded array), the body and the answer schemas — by reflection of their types, with `@ApiDoc`; bytes as `string`/`binary`, no answer as `204` —, and a response per status with the codes it may answer: the declared ones and only the common ones it may give: `api.INVALID_INPUT` when it reads a parameter or a body, `api.SESSION_EXPIRED` unless public, `api.IN_PROGRESS` (409) on a write that keeps its answer (a copy still on its way), `api.TOO_MANY_REQUESTS` when the API has a per-minute limit, then `api.UNAVAILABLE` and `api.INTERNAL` — each status once, with the codes it may carry, and the body `#/components/schemas/ApiErrorBody` (`OperationDoc.failure`, which a route of the app may use too). A parameter's bounds (`atLeast`/`atMost`) go in its schema as `minimum`/`maximum`, a list's count (`upTo`, `sortList`) as `maxItems`, and a type's `pattern` (a term of a list's order: `^(UNIT_PRICE|NAME)(:(asc|desc))?$`) as the item's `pattern`; a success says its `Server-Timing` header; a path variable is listed once. Security is per operation: a protected one names the scheme, a public one none. The operations are made when the document is, so the security may be set up after the actions. `api.FORBIDDEN`, `api.NOT_FOUND` and `api.TOO_MANY_REQUESTS` from the implementation are declared by its action: undeclared, the invoker answers `api.INTERNAL`. The schema is the types'; the wire is the codecs': keep the codec's field names those of the type (a test that writes a value with the codec and compares the names with the schema's properties catches a mismatch).

## Tests

`RestTestServer(api)` starts the API on a free port, with the same pipeline as production:

```kotlin
RestTestServer(api).use { server ->
    val response = server.client().bearer(token).header("X-Timezone", "Asia/Tokyo").get("/order/1")
    assertEquals(200, response.status)
    assertEquals("open", response.json().asJsonObject["status"].asString)
}
```

The `TestClient` sends any verb, with query, fixed or per-call headers and a text or byte body. The `TestResponse` carries `status`, `headers`, `body`, `bytes` and `json()`. Nothing is decompressed: the test sees the `Content-Encoding` as it came.

## What is not covered

- **415 for a wrong Content-Type** (Spring's `consumes`): check it in the handler, if the contract requires it.
- **Bean validation** (`@Valid`): validate in the handler and throw an application exception, with the mapping that reproduces the expected body.
- **A returned `String` goes out as `text/plain`**, as in Spring. For a JSON string, return `RawJson("\"…\"")`.
