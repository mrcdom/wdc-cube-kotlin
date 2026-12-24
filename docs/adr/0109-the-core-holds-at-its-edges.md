# 0109. The core holds at its edges

- **Date:** 2026-12-24
- **Status:** Accepted

## Context

A review of 2026-12-24 found five points where the core did less than it says:

- A parameter set as an array (`setParameter("name", arrayOf("a", "b"))`, which `setParameter` accepts) read as `"[Ljava.lang.String;@…"` through `getParameterAsString`, and as the default through the number getters: [0107](0107-a-repeated-name-is-read-by-its-first-value.md) read the first value of a list only.
- `QueryStringBuilder` wrote an `IntArray`, a `LongArray` or any other primitive array as `"[I@…"`. `ReflectArrayCompat`, public, had no user.
- `delivery()` was on `AbstractCubePresenter`, though a `Delivery` needs only what every presenter has (`app`, `isReleased`, `guard`): a presenter that is not a place's could not load off the turn. [0101](0101-a-dialogs-answer-is-guarded-and-the-journal-ends-at-the-commit.md) moved the dialog's owner there for the same reason.
- A navigation's commit kept the failure of the history and of each effect in the first one with `addSuppressed`, unchecked: on the JVM, an effect that threw again the failure already held made `addSuppressed` throw (a failure cannot suppress itself), and the effects after it did not run. `ScopeJournal.undo` and `CubeApplication.navigationAccepted` did the same. The rollback, the commit's listeners and the dialog's cleanup already checked, each with its own `!==`.
- `CubeApplication.getPresenter` and `forEachPresenter` were public, and only tests used them.
- On JavaScript, a form value read with `FormParam.asInt` took any whole number: `CoerceUtils.asInteger` (and `asShort`, `asByte`) returned a value that `is Int` at once, and there every number is a Double that passes that check whatever its size. `4294967297` came back as an `Int`. The JVM refused it.

## Decision

- **A value that holds several reads as several**, whatever holds them: a list, any other `Iterable`, or any array, the primitive ones included. `CubeIntent`'s typed getters read the first element, and `QueryStringBuilder` repeats the name once per element. One internal function, `elementsOf`, says what holds several. `ReflectArrayCompat` goes.
- **`delivery()` is on `AbstractPresenter`**, and a `Delivery`'s owner is any presenter.
- **One function joins failures**: `joined(first, next)` keeps `next` in `first` as suppressed, or gives `next` when there is no first, and never keeps a failure in itself. The commit (listeners, history, effects), the rollback, `ScopeJournal.undo`, the acceptance listeners and the dialog's cleanup use it, the ones that already checked included, so that the rule is written once.
- **Every number is read by its range.** `CoerceUtils.asByte`, `asShort` and `asInteger` take any number through the same range check, with no shortcut for one that already is of the type.
- **The application's presenters are its own.** `getPresenter` is internal, and `forEachPresenter` is protected: for the application and its test doubles, not for a screen. The Store's test double offers `presenterOf(scope)`.

## Consequences

- `CubeIntentAddressTest.aNameSetAsAnArray_readsItsFirstValue_andAnEmptyOneTheDefault` and `QueryStringBuilderTest.aPrimitiveArray_repeatsTheName_likeAList` cover the arrays.
- `AfterCommitTest.twoEffectsThatThrowTheSameFailure_reachTheCallerOnce_andTheOthersRun` covers the commit.
- `FormParamTest` now covers, on every target, a whole number sent as a double, a number that is not the whole one asked (the one that found the JavaScript defect), and who is wrong about a ciphered value: the server with no application or with one that takes no ciphered values, the client before the key. `ActionTest` covers `tryRunAction` with the turn free, held, and asked from inside an action.
- The public API changes: `delivery` moves to `AbstractPresenter`; `getPresenter` and `ReflectArrayCompat` leave it; `forEachPresenter` is protected. The 0.6.0 is not published, so no released version changes.
