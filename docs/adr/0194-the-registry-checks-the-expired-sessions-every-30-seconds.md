# 0194. The registry checks the expired sessions every 30 seconds

- **Date:** 2027-01-01
- **Status:** Accepted. Amends [0140](0140-the-background-work-gets-its-scheduler.md) and [0185](0185-the-backend-starts-in-the-reference-shape.md) (the registry's `expiryInterval` is gone)

## Context

`RemoteApplicationRegistry.init(scheduler, cleanUp, expiryInterval = 30.seconds)` let a caller choose how often the sessions past their life are released, and refused an interval that is not positive. ADR 0185 kept the parameter as an accepted deviation from the reference implementation of this design, whose registry checks at a fixed interval. No caller passed another value but one test, which waited for a release on a real scheduler with an interval of one second. The registry's other tests start it with a scheduler that counts what is scheduled and runs nothing, and call `removeExpireds` themselves.

## Decision

- **`init(scheduler, cleanUp)`**, as the reference: the release of the expired sessions runs every `EXPIRY_CHECK_INTERVAL`, 30 seconds, a private constant of the registry, as the flush runs every `FLUSH_INTERVAL_MS`.
- The two tests of the parameter are removed: `anExpiryIntervalThatIsNotPositive_isRefused_andStartsNothing`, which has nothing left to refuse, and `theCleanup_releasesWhatExpired_withoutBeingAsked`, which the reference has no counterpart of. What the release does is tested by calling `removeExpireds` (`ExpiredApplicationsTest`), and what `init` schedules and undoes by the counting scheduler (`RemoteApplicationRegistryTest`).

## Consequences

- Breaking for code written against 0.6.0 before it is published: a call that named `expiryInterval` no longer compiles; the interval is 30 seconds.
- A test that needs a session released calls `removeExpireds(now)`, with no scheduler and no waiting.
