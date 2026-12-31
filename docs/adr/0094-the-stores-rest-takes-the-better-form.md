# 0094. The Store's REST takes the better form

- **Date:** 2026-12-23
- **Status:** Accepted; amended by [0185](0185-the-backend-starts-in-the-reference-shape.md): the server's registry is started into `StoreApiImpls.REGISTRY` (`start(cleanUp)`), `newInvoker` is gone, and a test server starts the same process-wide `REGISTRY` Amended by [0188](0188-the-image-route-is-the-image-controller.md): the images are registered once, for the root and any context.

## Context

A review of 2026-12-23 found several points where the Store's REST could do better. The project owner accepted them as a block ("API e segurança"):

- The Store's REST wrote no security or cache headers: the sign-in's answer, with its tokens, went out without `Cache-Control: no-store`. `framework-rest` had the option (`securityHeaders`), with old defaults (`Pragma`, `Expires`, `X-XSS-Protection`; no `Referrer-Policy`).
- The sign-ins were counted per address twice: the REST made an invoker of its own (`StoreApiImpls.newInvoker()`), with its own count, and the remote views ran another. ADR 0091 and the code's own comments said one count.
- The origins allowed by CORS were fixed in the code, not read from the configuration.
- Two failures of the purchases went with a text of their own (`purchase.INVALID_ITEM`, `purchase.NOT_FOUND`), against the rule that only `api.INVALID_INPUT` keeps its detail (ADR 0065).
- The domain's refusals (its `AccessDeniedException`, `NotFoundException`, `TooManyRequestsException` and `InvalidRequestException`) left nothing in the log.
- A public action still read the token, when the call carried one: a database out of reach while the token was resolved failed the sign-in itself.
- `LocalActionRunner` ran the action without its contract, unless asked to copy it; a contract was checked again at each call; and an `ApiRegistry` took implementations after the server started.
- A CIDR prefix took a sign (`/+8`), and the peer's address was not trimmed.
- The image route said no `operationId` and no codes in its failures.
- The API, the images and the document were served only at the root, not under each deployed context.

## Decision

- **The Store's REST writes the security and cache headers** (`securityHeaders()`, `serverTiming()` in `StoreApiRoutes`), with new defaults in `framework-rest`: `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, and `Cache-Control: no-store` when the route set none.
- **One count of sign-ins per address for the server.** The REST serves the process's invoker (`StoreApiImpls.invoker`), the one the remote views run. A test server serves one of its own (`StoreApiImpls.newInvoker()`), to count from zero.
- **CORS from the configuration**: `server.cors.allowedHosts` (a desktop shell's three origins, `http://localhost:8080` and `http://store-wdc.localhost:8080` when none), `server.cors.allowCredentials` (default `true`, `false` with `allowAll`), `server.cors.allowAll`; the start stops on `allowAll` with credentials. A preflight is kept for 600 seconds.
- **A failure of a purchase goes with its code's text.** `purchase.INVALID_ITEM`'s is "A purchase has 1 to 1000 lines, each with a product and a quantity of at least 1."
- **The domain's refusals go to the log as warnings**, with their reason and without the stack (`ApiInvoker`): the four exceptions above. A refusal an implementation throws as its `ApiException` (`requireRole`'s 403, `AddressRateLimit`'s 429) is the action's answer, and is not logged.
- **A public action reads no token** (`RestRoute.anonymous`, set by `actions(…)` for a public contract): it runs for nobody, whatever the call carries.
- **A local call goes through its contract**: checked, and the action written into its request, so an action its contract cannot send fails in the server as it would in a client. `ActionContract.validate` remembers that it passed. **An `ApiRegistry` starts with the first `requireExactly` that passes**, and refuses an implementation after it.
- **A CIDR prefix is one to three ASCII digits**, and the peer's address is trimmed.
- **The image route documents itself**: `operationId` `productImage`, each failure with its code and a text (400: "The address names no product number", "size is not a number").
- **Under each deployed context too**: the backend serves `/<context>/api/…`, `/<context>/image/…` and `/<context>/openapi.json` (`StoreApiRoutes.configure(config, context)`), so a page published there reaches them by a relative address, behind a proxy that forwards only its prefix as well. They are registered after the session's id route and before the context's files.

## Consequences

- The tokens of a sign-in are kept by no cache. An application of `framework-rest` that relied on `Pragma`, `Expires` or `X-XSS-Protection` sets them in `headers`. This is a breaking change of 0.6.0, which is not out yet.
- A client that signs in over REST and over a remote view, from one address, meets one limit.
- nginx limits the sign-in per address at the root and under each context (`location ~ ^(/[^/]+)?/api/auth/`): the API under a context would otherwise go around it, with the backends' own limit off in the Docker setup.
- Each context's API keeps its own answers of the writes (`X-Request-Id`): a copy sent to another prefix is another call. A client uses one base address.
- A test that registers an implementation after its registry started fails at once.

## Status notes

- ADR 0091: the REST and the remote views share one count of sign-ins per address.
