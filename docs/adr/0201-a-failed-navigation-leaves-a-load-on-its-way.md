# 0201. A failed navigation leaves a load on its way, and the probe's trial leaves nothing

- **Date:** 2027-01-01
- **Status:** Accepted; amends [0042](0042-what-a-failed-navigation-cannot-undo-waits-for-its-commit.md), [0050](0050-a-load-runs-off-the-turn-of-the-actions.md), [0131](0131-a-load-reports-how-far-it-got.md) and [0144](0144-an-address-may-take-the-place-of-the-entries-back-to-where-a-place-began.md); amended by [0202](0202-an-action-inside-a-navigation-publishes-no-address.md) and [0203](0203-the-way-back-of-a-failed-navigation-gives-up-no-load.md)

## Context

A start of a `Delivery` inside a navigation ran its call only once the navigation was accepted, but made the earlier starts stale at once. So did `cancel()`. When the navigation failed, a load started before it, still on its way, answered to nobody: the scope came back with its "loading" mark, and nothing was left to end the wait. A list asked for page 2, followed by a trip to page 3 that failed, stayed "loading" with the rows of page 1.

`UndoProbe` tries each navigation as one that fails, so a load on its way was lost under a probe on every trip that loads. The probe did not tell it, since it does not walk the delivery's atomic counters. It left two marks of its own:

- the list of a presenter's children, `null` before the trial and empty after it, was reported as a difference;
- the trial published the address as it was undone. That took the mark of a `flipReplacing()`, so the real navigation made a new entry. After a step back it also put the page being left in the history again.

## Decision

- **A start or a cancel inside a navigation takes effect once the navigation is accepted**, whole: that is when the earlier starts become stale. A navigation that fails leaves the delivery as it was, and the answer on its way is applied.
- **Of several starts and cancels of one delivery in one navigation, redirects included, only the last counts.** The calls of the others, whose answers nobody would get, do not run.
- **A presenter whose last child left is as one that never had any.**
- **The probe's trial publishes no address**, and what the next address does to the history stays as it was before the trial, for the navigation that follows. A navigation that fails for real publishes, and takes the mark, as before; so does one cancelled during its trial, which no navigation follows.

## Consequences

- `UndoProbe.assertUndoable()` holds for a trip in which a reused presenter makes its first child, and the history under a probe is the one without it. A probe can be on for a whole suite.
- Until the navigation is accepted, the call of an earlier start still finds itself wanted (`Progress.wanted`).
- A start or a cancel asked from another coroutine while a navigation runs goes with that navigation, as any effect of `afterCommit`: when it fails, the cancel is lost.
- A navigation that runs outside an action holds no turn, so an answer may be applied while it runs. If it then fails, what the answer wrote is undone with the rest.
- Once a navigation is going back, a start or a cancel takes effect at once. A presenter it made that cancels, in its `release()`, a load of a presenter that stays gives that load up.
- The trial itself publishes nothing. A presenter that runs a guarded action of its own inside `applyParameters` publishes at the end of that action, in the trial too.
- A test that counted two calls for two starts of one delivery in one navigation now counts one.
- The tests are in `DeliveryTest`, `UndoProbeTest` and `HistoryUnderAProbeTest`.

## Alternatives considered

- **The token in the journal, brought back by a failure.** The token of the undone start would be given again, and a late answer could pass for the next one ([0042](0042-what-a-failed-navigation-cannot-undo-waits-for-its-commit.md)).
- **The probe leaving out the framework's own fields.** It would hide a defect of the framework's undo.
