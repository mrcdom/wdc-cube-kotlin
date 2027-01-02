# 0154. An action run in the process reads the application's clock

- **Date:** 2026-12-30
- **Status:** Accepted; amends [0133](0133-the-client-tells-its-language-and-time-zone.md); amended by [0169](0169-small-forms-settled-by-the-review-of-the-deviations.md): `setClock(clock)` fixes only the instant, and the zone is the client's

## Context

An application has a clock of its own ([0133](0133-the-client-tells-its-language-and-time-zone.md)): `CubeApplication.clock`, `timeZone` and `today()`, which a test fixed with `setClock(clock, timeZone)` (since [0169](0169-small-forms-settled-by-the-review-of-the-deviations.md), `setClock(clock)`, which fixes only the instant: the zone is always the client's). An action has its own too: `ApiContext.clock`, the server's, which a test of the API fixes with `ApiLocales.withClock`.

When the presenters run in the server's process (the remote view, the tests' `TestHost` and the Store's application mock), their actions run through a `LocalActionRunner`, and the action read the server's clock, not the application's. A test that fixed the application's day saw the presenter say one day and the action another: "today" was the fixed day on the screen and the real one in the answer. The time zone was already the application's (`locale`, asked at each call); the clock was not.

## Decision

**An action run in the process reads the application's clock.** `LocalActionRunner` takes `clock: () -> Clock?`, asked at each call, next to `locale`; the action's context (`ApiContext.clock`) is that clock, or the server's (`ApiLocales.clock`) when it gives none. `ApiInvoker.invoke` takes the clock as a parameter of the call.

- An application that runs its actions in the process passes its own: the WDC Store's `RemoteStoreApplication` and `StoreApplicationMock` do (`clock = { clock }`), so under a `TestHost`, which fixes the application's clock, their actions read the test's "now". `TestHost` passes nothing itself: the runner is the application's. The application's clock is the system's until a test fixes it, so nothing changes outside a test.
- `CubeApplication.clock` is never `null` (the system's when nothing is fixed), so for an application that passes it the fallback to the server's clock does not happen; it is there for a runner made without one.
- **The application's clock reaches only what reads the action's context** (`ApiContext.clock`, `today()`). What persistence and the tokens record stays on the server's clock, on purpose: the moment a purchase is recorded (`PurchaseRepositoryImpl`), a token's expiry and a remote session's are facts of the server, not of a client or a test. No action of the WDC Store reads the context's clock today; the change is for those that will (a due day, "today's" orders).
- The zone stays what it was: the one the caller tells (`locale`), resolved by the server's `ApiLocales`. The action's `today()` is the application's clock in the client's zone, the same day the presenter's `today()` gives.
- Over REST nothing changes: the server's clock, the zone of `X-Time-Zone`. A client cannot set the server's clock.

## Consequences

- A test that fixes the application's day fixes the day its presenters' actions read from their context; `app.setClock(null)` gives both the system's again. A purchase made in such a test is still recorded at the server's time.
- `LocalActionRunner` has a parameter more, with a default (`{ null }`): a runner made without it reads the server's clock, as before.
- `ActionRoutesTest.theApplicationsClock_isTheContextsInTheProcess_inTheCallsZone` shows the three cases: the application's clock in the process, the server's without one, the server's over REST.

## Alternatives considered

- **A clock sent with every call, over REST too.** A client would choose the server's "now": the day a purchase was made, the expiry of a token. The clock is the process's to share, not a request's.
- **Fixing the server's clock in the tests instead** (`ApiLocales.withClock`). It is one per server: two applications of one test, at two different moments, could not both be right.
