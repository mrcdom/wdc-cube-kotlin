# 0131. A load reports how far it got

- **Date:** 2026-12-26
- **Status:** Accepted. Amends [0050](0050-a-load-runs-off-the-turn-of-the-actions.md); extended by [0146](0146-a-long-action-reports-how-far-it-got-to-its-caller.md): the action reports too, and its reports reach the delivery's `Progress`, a `ProgressSink`; amended by [0201](0201-a-failed-navigation-leaves-a-load-on-its-way.md) (a start in a navigation that fails leaves the earlier call wanted)

## Context

A `Delivery` ([0050](0050-a-load-runs-off-the-turn-of-the-actions.md)) runs its call off the turn of the actions and hands the presenter one answer, in a turn of its own. A long call (an import of many rows, an upload, a report built on the server) has nothing to show until it ends: the screen says "loading" and nothing else. Showing how far it got by hand means leaving the delivery: a coroutine of the presenter's own, a token so that a stale call shows nothing, a check for a released presenter, and a way to keep fast reports from taking a turn each. Those are the guards the delivery already has for its answer.

The call also cannot tell when its work is no longer wanted: after a later start, `cancel`, or the presenter's release, it runs to its end and its answer is dropped.

## Decision

- **`Delivery.reporting(progressed)`** makes a delivery whose call reports how far it got. It answers a `Delivery.Reporting<T, P>`, made once in a field as the delivery is:

  ```kotlin
  val load = delivery<String>(failed = { … }) { scope.summary = it }
      .reporting<Int> { scope.rowsDone = it }

  load.start { progress ->
      for (row in rows) {
          if (!progress.wanted) break
          …
          progress.report(done)
      }
      summary
  }
  ```

  `Reporting` has `start`, `complementary` and `cancel`, as the delivery has.

- **`Delivery.Progress<P>`** is what the call gets:
  - `report(value)` hands `value` to `progressed`, in a turn of the actions of its own (`CubeApplication.deliverReport`, through `startOffTurn`, as an answer waits for its turn);
  - `wanted` is `false` once a later start (even one whose navigation then fails), `cancel`, the answer or the presenter's release made the call stale, so a long call can stop early.

- **A report is guarded as the answer is.** It is not applied:
  - for a start that is no longer the last;
  - after the answer of its start (a report whose turn comes after the answer is dropped);
  - for a released presenter;
  - once the application is released.

  A failure in `progressed` goes on as an action's would (`onActionFailure`).

- **Reports that come faster than their turns are merged: the newest wins.** A report waits in a box (an atomic exchange, no lock). Only a report that finds the box empty asks for a turn; that turn empties the box and applies the newest report. At most one turn waits for a call's reports at a time. If no turn can be started (`startOffTurn` throws), the box is emptied, so the next report asks again.

- **A report changes nothing in what a navigation waits for.** A counted delivery is among the pending ones until its answer, as before; a complementary one is never counted. A report settles nothing.

## Consequences

- A long load shows its progress through the same guards as its answer, with no coroutine, token or check of the presenter's own.
- A screen shows the newest report, not every one: a call that reports a thousand times while a turn waits costs that one turn (and one more if it reports while the turn is applying).
- The last report may come after the answer and then is not shown: a screen shows that the call ended from its answer, never from a report.
- A call that checks `wanted` stops early after a later start, a `cancel` or the presenter's release, instead of running to an answer nobody gets.
- `DeliveryProgressTest` (`framework-cube`) covers a later start, `cancel`, a report whose turn comes after the answer, a presenter released between a report and its turn, a failing `progressed`, the counting, and the merge, whose test counts the turns, so a report that asks for a turn each time is caught.

## Alternatives considered

- **A `Flow` of reports, collected by the presenter.** The presenter would collect it in a coroutine of its own and need the same guards by hand; a `Flow` also suspends the call when the collector is slow. With the default `startOffTurn`, and the Store's and the remote host's, a report launches its turn and returns at once; an application that runs it at once (the tests' `StoreApplicationMock`) applies the report on the call's thread when the turn is free.
- **Apply every report.** A fast call would take a turn per report, and the screen would draw values already old.
- **Reports in the answer's turn.** The screen would show nothing until the end, which is what progress is for.
