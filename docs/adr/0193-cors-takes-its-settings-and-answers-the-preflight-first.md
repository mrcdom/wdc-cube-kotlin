# 0193. CORS takes its settings, and answers the preflight first

- **Date:** 2027-01-01
- **Status:** Accepted. Amends [0106](0106-small-forms-take-the-clearest-shape.md) (the CORS options), [0116](0116-the-api-refuses-what-it-cannot-take-at-its-door.md) (where an entry is refused, and the text of the refusal), [0122](0122-what-a-request-must-have-is-said-alike.md) (`Cors.addVary`) and [0174](0174-the-framework-serves-the-actions-and-no-rest-toolkit.md) (`CorsOptions` is gone). `CorsSettings` copies its hosts, and `Cors.refusalOf` takes `null`: [0197](0197-the-task-routes-the-session-events-and-the-cors-settings-in-the-reference-form.md).

## Context

`framework-rest` installed CORS with a builder (`Cors.install(config) { … }` over `CorsOptions`: `anyOrigin()`, `allowOrigins(…)`, `allowCredentials`, `reflectClientOrigin`, `maxAge`, `allowMethods`, `exposedHeaders`, `path`), and the Store's backend kept its own `BackendServer.CorsSettings`, which checked the entries a second time, naming `server.cors.allowedHosts`. The reference implementation of this design has one shape: a `Cors` made from a `CorsSettings`, which refuses what is no policy when it is made. Most of the builder's options had one value in use: the Store always exposed `Server-Timing`, kept a preflight 600 seconds, allowed the same methods, on every path, and never reflected the client's origin.

## Decision

- **`Cors(settings).configure(config)`**, with **`CorsSettings(allowAll, allowedHosts, allowCredentials)`**, a class equal by its parts that keeps a copy of `allowedHosts` and throws `IllegalArgumentException` when made with `allowAll` and `allowCredentials` ("allowAll does not combine with allowCredentials: any site's page could act as the user"), with a wildcard that is not for https or writes a port ("Not a valid origin: '…' (a wildcard is only for https, with no port written)"), or with an entry that is no origin ("Not a valid origin: '…' (scheme://host[:port], or a host for https)"). `Cors.refusalOf` is internal. `Cors.install`, `CorsOptions`, `reflectClientOrigin`, `maxAge`, `allowMethods`, `path` and the configurable exposed headers are removed.
- **An origin is read as the reference reads it:** trimmed; one with a blank, `"null"`, or a `*` anywhere but as `://*.` in an entry, is no origin; a wildcard's domain is neither empty nor starts or ends with a dot, and a subdomain is longer than the domain. The scheme's default port is filled in on both sides.
- **The preflight is a `before` handler:** any `OPTIONS` with `Access-Control-Request-Method` is answered 204 on any path, and the handlers after it are skipped, the API's included: it carries the CORS headers and neither the API's security headers nor a `Server-Timing`. An allowed origin's preflight gets `Access-Control-Allow-Methods: GET, POST, PUT, PATCH, DELETE, OPTIONS`, the requested headers back as `Access-Control-Allow-Headers`, and `Access-Control-Max-Age: 600`; every answer to an allowed origin exposes `Server-Timing`.
- **`allowAll` answers `*` to every `Origin` that is not the server's own, `null` included.** Nothing can be read with it but what any page may read.
- **`Cors.addVary` adds nothing after a `*`**, which already varies by everything.
- **`Cors.allows(origin, allowed)` takes a `null` origin**, and allows nothing with it. `Cors.isSameOrigin(origin, host)` is internal and tested.
- **The Store's backend resolves its policy with `BackendServer.resolveCorsSettings(config)`**, from `server.cors.*`, with `DEFAULT_ALLOWED_HOSTS` when none are listed, and prefixes a refusal with `server.cors: `.

## Consequences

- Breaking for code written against 0.6.0 before it is published: `Cors.install(config) { allowOrigins(…); allowCredentials = true }` becomes `Cors(CorsSettings(false, listOf(…), true)).configure(config)`; `anyOrigin()` is `CorsSettings(true, listOf(), false)`.
- An application that needs other methods, another age, other exposed headers or CORS on only some paths writes its own handler.
- `CorsTest` holds the reference's fourteen cases; `SecurityHeadersTest.aPreflight_isCorsToAnswer_beforeTheApi` shows the preflight answered before the API's handlers; `CorsSettingsTest` the backend's prefix.
