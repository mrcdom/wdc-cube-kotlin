# 0198. What a presenter keeps for itself is its own state, not its scope's

- **Date:** 2027-01-01
- **Status:** Accepted; amends [0061](0061-a-scope-goes-as-a-patch-of-what-changed.md), [0086](0086-the-remote-views-contract-is-generated-from-the-scopes.md), [0113](0113-small-choices-settled-by-the-better-form.md), [0137](0137-presenters-are-tested-on-a-test-host.md), [0157](0157-a-forms-checks-run-together-and-each-mark-is-declared-next-to-its-field.md) and [0181](0181-a-prop-is-named-by-its-property-once.md); amended by [0199](0199-an-answer-that-fails-fails-the-action-it-waited-for.md) (a screen shown by the answer of a load fails the action that gives it its turn)

## Context

A presenter holds state no view reads: the tabs it made, the record as the server answered it, who it tells of a change. A failed navigation must take it back, and only a scope's field is taken back ([0040](0040-a-failed-navigation-is-undone-not-walked-back.md)). So it went in the scope, as `prop(initial, sent = false)`: what the view reads and what it must not know sat side by side, and every reader of a scope's fields had to know the flag and leave those fields out.

Two gaps were found with it:

- the generator of the view contract took a map without looking at its values, so a `Map<String, List<Tab>>` of presenters passed, and failed only when a remote client was shown the screen;
- an application's tests never wrote a scope, so such a screen passed them too.

## Decision

- **What a presenter keeps for itself is a property of the presenter**, by `state`: `private var row: CustomerRow? by state(null)`. A failed navigation takes it back as a scope's field. It is no field of the scope, so it goes to no client and a change to it draws nothing. It may hold anything. Its name, the property's, is for the messages (`CustomerPresenter.tabs`).
- **A form's own state** (`FormChecks`'s submitted and changed) is made the same way.
- **Every field of a scope goes to the client.** `prop` and `keptProp` no longer take `sent`.
- **The generator refuses what is no data**: a field or an event's value whose declared type has a presenter, the application, or a scope inside a value, at any depth, a map's values and a structure's properties included.
- **A value that cannot be written fails with its field's name**: `CustomerScope.tabs cannot be written: it holds a DataTab, which is no data`. So does a list that leads back to itself, through other lists and maps.
- **The test host writes what it draws.** When a navigation is accepted and after each action, `TestHost` writes the scopes on show, from `CubeApplication.rootScope()`, as the remote host would: whole the first time, then what changed. One that cannot be written fails the test. It is always on. A screen shown by the answer of a load fails the test as any failure off the turn does ([0165](0165-a-task-learns-it-is-no-longer-wanted-and-a-cancelled-one-leaves-the-queue.md)): at once, or at the next call to the host.

## Consequences

- An application moves each `sent = false` field from the scope to its presenter; one left behind does not compile. The WDC Store had none.
- A session whose scope cannot be written still fails, now with a message that names the scope and the field: a screen with a piece silently left out would be wrong and say nothing. The generator and the test host find it before.
- A `ScopeValue` writes itself, so the scope does not see inside it: one that leads back to itself is not told by its field's name.
- The undo probe compares the value of a presenter's `state`, as it does a scope's field.

## Alternatives considered

- **Keeping `sent = false`.** It worked, but it keeps in the scope what is not shown, and each new reader of a scope's fields has to know it.
