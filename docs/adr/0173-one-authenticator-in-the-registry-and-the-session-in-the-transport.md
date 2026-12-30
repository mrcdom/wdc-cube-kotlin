# 0173. One authenticator in the registry, and the session in the transport

- **Date:** 2026-12-30
- **Status:** Accepted. Amends [0048](0048-an-action-for-some-roles-declares-and-checks-them.md) (the caller is the framework's user, not a type of the application).

## Context

The review of [0169](0169-small-forms-settled-by-the-review-of-the-deviations.md) weighed who calls an action and where the client's credentials live:

- The caller was a type of the application (`ApiContext<P>`, `ApiCaller`), and the Store turned a token into it in three steps (`SecurityContext`, `StorePrincipal`, `StoreCaller`).
- The token was resolved in two places: the REST authenticator and a function given to the runner in the process. Two places to keep in step for one rule.
- On the client, `HttpActionRunner` held the session, renewed it and made the request id and the locale, and `ActionCall` carried the token. The client id and the writing of the headers lived in the Store's client, though no platform shapes them.

## Decision

- **The registry takes one `ApiAuthenticator`**, which turns an access token into the framework's `SecurityContext`. The invoker asks it (`callerOf`) for a call over REST and for one made in the process alike. `ApiContext` has no type parameter: it carries `user`, with `requireUser()` and `requireRole(roles)`. A user with no id is still a caller; what needs an id refuses with `api.SESSION_EXPIRED`.
- **On the client, the runner knows no session.** `SessionTransport(http, session, clientId, locale)`, in the framework, writes every header, holds the token, renews once on a 401 coded `api.SESSION_EXPIRED`, and makes one request id per write, kept for the resend after a renewal. `HttpActionRunner` only encodes and decodes, and `ActionCall` holds `method`, `uri`, `body`, `public`, `acceptsBytes` and `prefersTask`. Each platform gives only its `ApiTransport` (`send`, `newId`).

## Consequences

- The headers on the wire are the ones before, in the same order and with the same values. `SessionTransportTest` holds them.
- A failure while a token is resolved leaves as a refusal of the API: `api.UNAVAILABLE` when the sessions are out of reach, `api.INTERNAL` otherwise.
- The client id is one per runner, and each application makes one runner.
