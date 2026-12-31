# 0173. One authenticator in the registry, and the session in the transport

- **Date:** 2026-12-30
- **Status:** Accepted. Amends [0048](0048-an-action-for-some-roles-declares-and-checks-them.md) and [0163](0163-every-implementation-is-an-object-made-for-each-call.md) (the caller is the framework's user, and `ApiContext` has no type parameter), and [0009](0009-suspending-http-on-every-client.md), [0046](0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md), [0066](0066-the-runner-renews-the-session.md) and [0133](0133-the-client-tells-its-language-and-time-zone.md) (the headers and the renewal of the session are `SessionTransport`'s, and `BaseHttpTransport` is gone). Amended by [0186](0186-the-registry-owns-the-invoker.md): the registry is `ApiRegistry(transactions, authenticator)` and makes the invoker.

## Context

The review of [0169](0169-small-forms-settled-by-the-review-of-the-deviations.md) weighed who calls an action and where the client's credentials live:

- The caller was a type of the application (`ApiContext<P>`, `ApiCaller`), and the Store turned a token into it in three steps (`SecurityContext`, `StorePrincipal`, `StoreCaller`).
- The token was resolved in two places: the REST authenticator and a function given to the runner in the process. Two places to keep in step for one rule.
- On the client, `HttpActionRunner` held the session, renewed it and made the request id and the locale, and `ActionCall` carried the token. The client id and the writing of the headers lived in the Store's client, though no platform shapes them.

## Decision

- **The registry takes one `ApiAuthenticator`**, which turns an access token into the framework's `SecurityContext`. The invoker asks it (`callerOf`) for a call over REST and for one made in the process alike. `ApiContext` has no type parameter: it carries `user`, with `requireUser()` and `requireRole(roles)`. A user with no id is still a caller; what needs an id refuses with `api.SESSION_EXPIRED`.
- **On the client, the runner knows no session.** `SessionTransport(http, session, clientId, locale)`, in the framework, writes every header, reads the token from the session it asks for at each call (`session()`), renews once on a 401 coded `api.SESSION_EXPIRED`, and makes one request id per write, kept for the resend after a renewal. `HttpActionRunner` only encodes and decodes, and `ActionCall` holds `method`, `uri`, `body`, `public`, `acceptsBytes` and `prefersTask`. Each platform gives only its `ApiTransport` (`send`, `newId`).

## Consequences

- The headers on the wire are the ones before, in the same order and with the same values. `SessionTransportTest` holds them.
- A failure while a token is resolved leaves as a refusal of the API: a refusal the authenticator throws itself (an `ApiException`, such as `api.SESSION_EXPIRED`) as it is; `api.UNAVAILABLE` when the sessions are out of reach; `api.INTERNAL` for anything else, a failure of the domain included, which no action declares for its token (`ApiInvoker.callerOf`).
- The client id is one per runner, and each application makes one runner.
