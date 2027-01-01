# 0174. The framework serves the actions, and no REST toolkit

- **Date:** 2026-12-30
- **Status:** Accepted. Amends [0047](0047-the-repositories-are-not-served-over-http.md) (what `framework-rest` holds), and [0045](0045-an-action-is-a-rest-route-declared-in-a-contract-module.md), [0065](0065-the-actions-answer-and-record-alike-in-process-and-over-rest.md), [0088](0088-a-405-says-the-methods-the-path-has.md), [0110](0110-the-api-names-its-tokens-and-its-calls-alike.md), [0116](0116-the-api-refuses-what-it-cannot-take-at-its-door.md), [0122](0122-what-a-request-must-have-is-said-alike.md) and [0134](0134-the-generators-and-the-migrations-are-modules-of-the-framework-and-a-text-has-plural-and-select.md) (`ApiDispatcher` and `JavalinApiRoutes` serve the actions, and `RestApi` and `RestCall` are gone). Amended by [0186](0186-the-registry-owns-the-invoker.md): `ApiDispatcher(registry, tasks)` and `JavalinApiRoutes.configure(config, prefix, registry, dispatcher)`. `CorsOptions` is gone, by [ADR 0193](0193-cors-takes-its-settings-and-answers-the-preflight-first.md) The tasks' routes are the fallback's: [0197](0197-the-task-routes-the-session-events-and-the-cors-settings-in-the-reference-form.md).

## Context

Since [0047](0047-the-repositories-are-not-served-over-http.md) the repositories are not served over HTTP: what reaches the network is the actions. `framework-rest` was still a general REST toolkit of 4,412 lines of main code, made of:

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
  - every failure as the API's error body, with `Retry-After` on a 429 whose failure carries its `seconds`.
- **The OpenAPI is written from the contracts:** `OpenApiWriter`, with `customize` for the routes beside the API. The Store adds its image route there.
- **`framework-rest` is the thin Javalin binding:**
  - `JavalinApiRoutes.configure(config, dispatcher, base)` installs one route per contract and the tasks' routes;
  - `beside(config, path)` adds, to a route the application serves itself next to the API, the API's before and after filters: the whole body received first, with a 413 in the API's failure body past the limit, and the security headers and `Server-Timing: total`. It serves no route, and any other failure of that route goes as the API's failure body only through `answerFailure`;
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
