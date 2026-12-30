# 0174. The framework serves the actions, and no REST toolkit

- **Date:** 2026-12-30
- **Status:** Accepted. Amends [0047](0047-the-repositories-are-not-served-over-http.md) (what `framework-rest` holds).

## Context

Since [0047](0047-the-repositories-are-not-served-over-http.md) the repositories are not served over HTTP: what reaches the network is the actions. `framework-rest` was still a general REST toolkit of 4,373 lines, made of:

- its own pipeline (`RestApi`, routes, calls, responses);
- access rules and matchers;
- a mapping of exceptions;
- transactional routes nothing used;
- a Gson mapper;
- an OpenAPI generator that read the routes by reflection;
- a per-minute limit the Store did not turn on.

The actions were one extension on top. A reader had to learn a framework the application no longer needs, and the OpenAPI was built from the routes, not from the contracts that define the actions.

## Decision

- **`framework-api-server` dispatches the actions with no web server:** `ApiDispatcher(invoker, contracts, tasks)` and its one entry point, `dispatch(ApiRequest): ApiResponse`. It does:
  - the routing, and the 404 and the 405 with `Allow`;
  - the caller, from the bearer token through the invoker's authenticator;
  - the copies of a write (`IdempotentWrites`) and the tasks (`ApiTasks`);
  - `Cache-Control: no-store` and `Server-Timing`;
  - every failure as the API's error body, with `Retry-After` on a 429.
- **The OpenAPI is written from the contracts:** `OpenApiWriter`, with `customize` for the routes beside the API. The Store adds its image route there.
- **`framework-rest` is the thin Javalin binding:**
  - `JavalinApiRoutes.configure(config, dispatcher, base)` installs one route per contract and the tasks' routes;
  - `beside(config, path)` serves a route next to the API with the same body limit, security headers and failure body;
  - it also holds `document`, CORS, the client address and `RestTestServer`.
  
  It is a module of its own, so Javalin stays out of `framework-api-server`, as `framework-cube-remote-backend-javalin` does for the remote host.
- **Gone:**
  - `RestApi` and its pipeline;
  - the access rules;
  - `ExceptionMapping`;
  - `RestTransactions`;
  - the Gson mapper;
  - the reflective generator;
  - `RateLimit` and the Swagger UI.

## Consequences

- The wire of the actions is the one before. Four edges changed:
  - the security headers and `Server-Timing` reach every answer under `/api`, the remote view's session init included;
  - the task of a public action is looked at without resolving a token;
  - a caller with no id keeps its answers by its client id;
  - a path value that is not well percent-encoded is a 400.
- `docs/openapi.json` lost one clause about the per-minute limit, which no longer exists.
- The starter keeps `RestApi` until it moves to 0.6.0, where it serves its actions with `JavalinApiRoutes`.
