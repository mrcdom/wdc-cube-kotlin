# 0202. An action inside a navigation publishes no address

- **Date:** 2027-01-02
- **Status:** Accepted; amends [0004](0004-actions-are-guarded-scope-fields.md), [0132](0132-an-address-may-take-the-place-of-the-current-history-entry.md) and [0201](0201-a-failed-navigation-leaves-a-load-on-its-way.md)

## Context

An action publishes the address when it ends, since it may have changed what the presenters publish. A presenter may run an action of its own inside `applyParameters`: it runs in the same turn, in the middle of the navigation. Its publication then told the client an address half made:

- on the first navigation, the address of no place;
- on a reused presenter, the new parameters under the place being left. When the navigation failed, that address stayed in the history;
- after a `flipReplacing()`, it took the mark, and the navigation's own address made a new entry.

Under an `UndoProbe` the trial published it too, against what [0201](0201-a-failed-navigation-leaves-a-load-on-its-way.md) says of a trial. And when that action redirected the navigation, its guard took the end of the trial for a failure of the action, and told the application of an unexpected error.

## Decision

- **An action that ends inside a navigation, before its composition is accepted, publishes nothing.** The navigation publishes once, when it ends, accepted or undone. Inside means in the coroutine context `applyParameters` runs in, which a coroutine started in that context inherits, and the redirects of the navigation are part of it.
- **Inside a probe's trial, no action publishes**, not even one whose redirect already ended. A navigation asked after a redirect of the trial failed is part of the trial too: it used to be accepted for real.
- **The end of a trial is an `Error`**, which the guard of an action lets by.

## Consequences

- The actions a navigation runs on the way add no publication of their own, and when it fails they leave no address in the history. An action that redirects still publishes when it ends, after the redirect published: by then the redirect has ended, accepted or undone.
- An action outside the navigation's context still publishes at its end. It runs during a navigation only when that navigation runs outside an action, which holds no turn.
- `CubeApplication.updateHistory()`, called directly, still publishes at once.
- A redirect that fails for a reason of its own is still told by the guard of the action that made it, and under a probe it is told twice: in the trial and in the navigation that follows.
- A presenter that catches every `Throwable` around a redirect still catches the end of a trial.
- The tests are in `TestHostTest`, `HistoryUnderAProbeTest` and `UndoProbeTest`.

## Alternatives considered

- **The hosts ignoring a publication while a navigation runs.** Each host would repeat the rule, and the mark of `flipReplacing()` is the application's.
