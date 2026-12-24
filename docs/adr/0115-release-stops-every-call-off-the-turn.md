# 0115. Release stops every call off the turn

- **Date:** 2026-12-24
- **Status:** Accepted

## Context

A review of 2026-12-24 found:

- `CubeApplication.release` cancelled only the scope where `startOffTurn` runs a [Delivery]'s call by default. An application that launches the calls elsewhere, as the Store does on its presenters' scope (`StoreApplication.startOffTurn`), kept them running after its release, a call waiting for a permit included; only their answers were dropped. A call started after the release still ran. The gap was in the hosts that run the presenters in the process (Compose and the native views); the remote host already cancelled its own scope with the session.
- `InMemoryClientStorage`, the default of both client stores, was a plain map, read and written from the turn of the actions and off it (a release, a sign-out).
- `PresenterBase.release` had no default: a presenter that does not extend `AbstractPresenter` had to write an empty one.

## Decision

- **Release stops the calls wherever they run.** Each call off the turn records its coroutine's `Job` while it runs; `release` cancels every one of them, then the default scope, and from then on a call starts nothing. A counted call also records how it settles as soon as it is counted, so a call cancelled before its coroutine starts, which never runs its own `finally`, is settled by the release. An override of `startOffTurn` runs the call in a coroutine of its own (a `launch`), which this cancels.
- `InMemoryClientStorage` keeps its values in a concurrent map.
- `PresenterBase.release` does nothing by default.

## Consequences

- After a release, `deliveriesPending` comes back to 0: a cancelled call settles as one that ran, and so does a call that never started.
- An override that runs the call in a coroutine it shares with other work (a worker that runs the calls in turn) has that coroutine cancelled whole by the release.
- `DeliveryTest.releasingTheApplication_stopsTheCallsItLaunchedElsewhere_andStartsNoneAfter` and `DeliveryTest.aCallCancelledBeforeItStarts_isSettledByTheRelease` cover it.
