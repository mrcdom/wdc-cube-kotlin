# framework-rest

The actions of [`framework-api`](../br.com.wdc.kt.framework.api/README.md) served on **Javalin 7** (JVM, Java 21). It is a thin binding: what each request gets is `ApiDispatcher`'s, of [`framework-api-server`](../br.com.wdc.kt.framework.api.server/README.md), which has no web server of its own. This module hands each request under the API's base to it and sends its answer back, and adds what belongs to the web server: the security headers, `Server-Timing`'s total, the body read in full before any answer, CORS, and the client's address behind a proxy. It is no general REST toolkit. A route that is no action is the application's own Javalin route, served beside the API with the same headers.

Published on Maven Central as `io.github.mrcdom.wdc.kt:framework-rest`. Brings along `framework-api-server` (and, through it, `framework-api`, `framework-domain` and `framework-commons`), Javalin and kotlinx-coroutines.

```kotlin
dependencies {
    implementation("io.github.mrcdom.wdc.kt:framework-rest:0.5.0")
}
```

What came with each version is in the framework's [release notes](../README.md#050-release-notes).

## Example

```kotlin
// framework-api-server: who calls, and what each action does; a registry that has started (requireExactly)
val tasks = ApiTasks(scheduler)                              // the long actions followed as tasks, if any

Javalin.create { config ->
    config.http.maxRequestSize = 1_000_000                   // a larger body is refused, 413
    ClientAddress.install(config, TrustedProxies(listOf("172.30.0.10")))
    Cors(CorsSettings(allowAll = false, allowedHosts = listOf("https://shop.example"), allowCredentials = true))
        .configure(config)

    // each action at its method and route under /api; any other path (the tasks', /api/tasks/{task}) is the dispatcher's
    JavalinApiRoutes.configure(config, "", registry, ApiDispatcher(registry, tasks))

    // a route that is no action, with the API's headers and failures
    JavalinApiRoutes.beside(config, "/logo/{size}")
    config.routes.get("/logo/{size}") { ctx -> ctx.contentType("image/png").result(logo(ctx.pathParam("size"))) }

    // the document, from the contracts (framework-api-server's OpenApiWriter)
    JavalinApiRoutes.document(config, "/openapi.json", OpenApiWriter(ORDER_CONTRACTS).apply { title = "Orders" }.toJson())
}.start(8080)
```

## The routes

`JavalinApiRoutes.configure(config, prefix, registry, dispatcher)` registers one Javalin route per contract of the registry, at its method and route under `base` = `<prefix>/api` (`prefix` is `""` or a frontend context, `/react`), fixed segments first (`/orders/mine` before `/orders/{orderId}`); and, after them, a route for every other path under `base`, so a path no action has is answered by the dispatcher too: the tasks' (`<base>/tasks/{task}`, when the dispatcher follows tasks), or its refusal (404 `api.NOT_FOUND`, or 405 `api.METHOD_NOT_ALLOWED` with `Allow`). Each request goes to `ApiDispatcher.dispatch` as an `ApiRequest` (the method, the path under the base, the query, the headers, the body and `ctx.ip()`), and the `ApiResponse` goes out as it is; a `Location` under the API (a task's, `/tasks/<id>`) gets the base before it. What the dispatcher does with it (the caller from the bearer token, the copies of a write, the tasks, the failures and their bodies) is in [`framework-api-server`](../br.com.wdc.kt.framework.api.server/README.md#over-http-the-dispatcher).

The web server takes the first route that matches: a route of another component under the base (a remote view's session id at `/api/session/init`) is registered before `configure`. Two dispatchers at two bases (`/v2/api` and `/api`) go together.

Every answer under the base, a refusal included, and every route registered with `beside(config, path)`:

- **is answered once its whole body is received.** A route that answers first (a refusal of the path or of the token) would leave the rest of the body on its way: the server then closes the connection with data unread, which resets it, and the client may lose the very answer it was sent. A body over the server's limit (`config.http.maxRequestSize`) is refused, 413, with the API's failure body (`api.INVALID_INPUT`, "The request's body is larger than the server takes"), whatever exception handler the server has;
- **carries the security headers** (`securityHeaders(ctx)`): `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, and `Cache-Control: no-store` unless the route said how its answer may be kept (an image's `no-cache`, with its `ETag`);
- **says the time the server spent on it**: `Server-Timing: total;dur=<ms>`, after the `action` measurement the dispatcher wrote for an action carried out (`action;dur=1.234, total;dur=1.500`), which the client's `HttpActionRunner` reads. A refusal says the total only. A page on another origin reads it because `Cors` exposes it.

A route served beside the API answers its failures as the API does: `JavalinApiRoutes.answerFailure(ctx, ApiException(...))` writes the status and `{"code", "message", "params"}`, with `Cache-Control: no-store`, and `Retry-After` on a 429 that says its seconds. A server's last exception handler may answer with it too (`ApiException(Api.Error.INTERNAL)`). `JavalinApiRoutes.document(config, path, json)` serves a JSON document (the OpenAPI one) with the security headers.

## CORS

`Cors(settings).configure(config)` answers CORS for the whole server: the API, the pages and the WebSocket hosts alike. A page of an allowed origin gets the headers that let it read the answers; one of another origin gets none (its browser then keeps the answer from it), but the request is served, not refused.

- `CorsSettings(allowAll, allowedHosts, allowCredentials)` says who: `allowAll` lets any origin read (`Access-Control-Allow-Origin: *`) and none with credentials; otherwise the origins of `allowedHosts`, with `Access-Control-Allow-Credentials: true` when `allowCredentials`. Made with `allowAll` and `allowCredentials`, a wildcard that is not for https or writes a port, or an entry that is no origin, it throws `IllegalArgumentException`, saying why.
- An entry is an origin as the browser sends it (`scheme://host[:port]`, `tauri://localhost`); a host alone means https; `*.example.org` allows the subdomains of `example.org` on https at its default port, not the domain itself. Origins are compared by their parts, the scheme's default port filled in: `https://x:443` is `https://x`. `Cors.allows(origin, allowed)` answers the same for what else a page of another site may reach (a remote view's socket); an entry that is no origin allows nothing.
- The preflight (an `OPTIONS` with `Access-Control-Request-Method`) is answered 204 for any path, before routing and before any other handler, a session's included: the browser sends none. It carries `Access-Control-Allow-Methods: GET, POST, PUT, PATCH, DELETE, OPTIONS`, the `Access-Control-Request-Headers` the browser asked for as `Access-Control-Allow-Headers`, and `Access-Control-Max-Age: 600`.
- An allowed origin's answer exposes `Server-Timing` (`Access-Control-Expose-Headers`).
- Every answer carries `Vary: Origin`, unless `allowAll`: a shared cache keeps one copy per origin, the one asked without `Origin` included. `Cors.addVary(ctx, header)` adds another name after it, once (not after a `*`).
- A request from the server's own origin (its `Origin` names the request's `Host`, the scheme's default port filled in) is not a CORS request and gets no CORS headers.

## The client's address

`ClientAddress.install(config, TrustedProxies(...))` makes `ctx.ip()` the client's address on every route: behind a proxy, the address that connects is the proxy's, and the proxy tells the client's in `X-Real-IP`, which it overwrites. The header is believed only on a connection from one of the trusted proxies; from anyone else, it is whatever the client sent. The dispatcher hands it to the actions (`ApiContext.clientAddress`), and a per-address limit counts it.

## Tests

`RestTestServer` starts a Javalin in process, on a free port at `127.0.0.1`, on virtual threads as a server runs, and hits it over real HTTP:

```kotlin
RestTestServer(registry).use { server ->                     // its dispatcher, at /api; or (registry, dispatcher, prefix)
    val response = server.client().bearer(token).get("/api/orders/1")
    assertEquals(200, response.status)
}

// or with whatever else the server has: CORS, the routes beside the API
RestTestServer { config ->
    Cors(CorsSettings(allowAll = true, allowedHosts = listOf(), allowCredentials = false)).configure(config)
    JavalinApiRoutes.configure(config, "", registry, ApiDispatcher(registry))
}.use { server -> … }
```

The `TestClient` sends any verb, with query, fixed or per-call headers and a text or byte body. The `TestResponse` carries `status`, `headers`, `body` and `bytes`. Nothing is decompressed: the test sees the `Content-Encoding` as it came.

## Files

```
src/main/kotlin/br/com/wdc/framework/rest/
├── JavalinApiRoutes.kt     # The dispatcher's routes on a Javalin, the routes beside them, their headers and failures
├── Cors.kt                 # CORS for the whole server
├── CorsSettings.kt         # Which origins, with or without credentials
├── ClientAddress.kt        # ctx.ip() behind a trusted proxy
└── testing/RestTestServer.kt  # A Javalin in process, its client and its answers
src/test/kotlin/br/com/wdc/framework/rest/
├── action/                 # The actions over HTTP: routes, failures, copies of a write, tasks, sort terms
├── SecurityHeadersTest.kt  # The headers under the base, beside it, on the preflight, and nowhere else
├── ServerTimingTest.kt
├── UnreadRequestBodyTest.kt  # Nothing answers before the whole body arrived
├── RequestSizeTest.kt      # 413 with the API's failure body
├── FailureBodyRestTest.kt  # The failure body of an exception no one handled and of a body too large; a route beside
├── CorsTest.kt
└── ClientAddressTest.kt
```
