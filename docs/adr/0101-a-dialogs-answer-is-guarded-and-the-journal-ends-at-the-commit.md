# 0101. A dialog's answer is guarded, and the journal ends at the commit

- **Date:** 2026-12-23
- **Status:** Accepted; amends [0040](0040-a-failed-navigation-is-undone-not-walked-back.md), [0062](0062-a-value-set-again-equal-is-no-change-and-a-field-is-drawn-again-alone.md)

## Context

A review of the core found a few places where it did less than its own rules ask:

- `Dialogs` answered a dialog with no guard of its own. A failure while the next dialog came up went up to whoever dispatched the event, and the address was not published again.
- The owner of a dialog had to be an `AbstractCubePresenter`, although what the queue reads of it, `isReleased` and the guard, belong to `AbstractPresenter`.
- A field's `touch` took its tick in one step, where a set marks the field as being stamped first. A write that read the stamp between the two missed the touch.
- `setSilently` refused a field by its current value only: a field that had held a scope and now held `null` was taken, though its patch goes as a view's id.
- A navigation's journal kept taking changes after its commit started, when nothing is given back any more.
- Of the intent's number readers, only `BigDecimal` and `BigInteger` said in the log that a parameter was not a number.
- The listeners of a released presenter and of an accepted navigation were named `on…`, which reads like an event a scope declares.

## Decision

- **A dialog's answer runs in the application's turn, guarded.** The dialog leaves the queue, and the next one comes up. If it cannot, that is the application's unexpected error, and the queue is emptied: no dialog stays on screen that answers nothing, and the next question asked starts the queue again. The user's answer still reaches its owner, guarded as the owner's action (`onActionFailure`). An answer to a dialog no longer first in the queue, or of a released owner, runs nothing. The address is published again in every case.
- **A dialog's owner is an `AbstractPresenter`.**
- **`touch` marks the field as being stamped first**, as a set does.
- **`setSilently` refuses a field that ever held a scope**, whatever it holds now.
- **The journal ends where the commit starts:** a change made after it goes to no journal (`CubeNavigation.openJournal`).
- **Every number reader of `CubeIntent` logs a parameter that is not a number** and gives the default.
- **The listeners are `whenPresenterReleased` and `whenNavigationAccepted`.** They are internal.

## Consequences

- An application that called `Dialogs.confirm` or `alert` with an `AbstractCubePresenter` compiles as before; one with another `AbstractPresenter` now can. The compiled signatures changed; `Dialogs` is new in 0.6.0, which is not published, so no binary depends on the old ones.
- The core's tests now cover the form values' rules, a silent event, the history and a field that fail while a navigation is undone, a lambda the undo probe sees replaced, and a dialog that fails to come up. A touch made while a write reads the field, and a change after the commit, have no test of their own: the first is a race, the second has no effect a test can see, as nothing is undone after the commit.
