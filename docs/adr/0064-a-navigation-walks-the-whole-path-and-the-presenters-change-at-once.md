# 0064. A navigation walks the whole path, and the presenters change at once

- **Date:** 2026-12-22
- **Status:** Accepted. Amends [0050](0050-a-load-runs-off-the-turn-of-the-actions.md) (how a presenter is known to be released)

## Context

The Kotlin and the Java framework are the same architecture on two platforms. They differ only where a platform forces it; anywhere else, both take the better of the two solutions. A comparison of their cores found three differences that no platform forces:

- **The path of a navigation.** In Kotlin, `CubeApplication.navigate()` and `CubeNavigation.step(place)` were public. An application could build a navigation of any places, in any order, and so leave out a guard on the way: a path to the Home without `RestrictedPresenter` reaches the Home with no user. Java always walks the target place's path.
- **Whether a presenter is released.** A `Delivery` drops an answer, and the dialogs drop a question, whose presenter is released. Kotlin found that out by looking for the presenter among the application's live ones (`isLive`): a walk of the map at each answer, and an answer that depends on the moment the map changes. Java keeps a flag on the presenter, set when it is let go, and asks it (`isReleased()`).
- **The map of presenters during the commit.** Both frameworks changed the application's map in place when a navigation was accepted: the accepted ids were taken out, the presenters left out were released one by one from that same map, and then the map was emptied and filled again. A reader off the turn of the actions, such as a view or the answer of a `Delivery`, could find a mix of the two compositions, or no presenter where one was. A presenter being released found its parent missing although the parent stayed.

## Decision

- **A navigation always walks the whole path of its place.** `CubeApplication.navigate()`, `CubeNavigation` and its `step` are internal to the framework. An application navigates with `flip(place)`, `flip(address)` or `flip(intent)`, which step through `place.path` from the root. The framework's tests of the navigation engine, which build paths of their own, moved from the Store's tests into `framework-cube`'s.
- **A presenter knows it is released.** `AbstractPresenter.isReleased` (`isReleased()` from Java) is set when a navigation lets the presenter go, or a failed navigation releases one it made, or the application is released. It is set before the presenter's own `release()`. `Delivery` and `Dialogs` ask it. `CubeApplication.isLive` is gone.
- **The commit swaps the map at once.** It builds the map of the accepted presenters and puts it in the application's place with one assignment, to a `@Volatile` field, so a reader on another thread finds one map or the other. Only then does it release the presenters left out (the replaced ones and the ones it made that were not accepted), leaves first, in one pass. A navigation reads the application's map when it needs it, so one that waited for another sees the composition that one left. The application's own `release()` does the same: it leaves the application with an empty map at once, then releases the presenters it had, leaves first.

This goes to Java too: the presenter map swapped at once (report 8.25). Java already walks the path and keeps the flag.

## Consequences

- No path can leave a guard out. A test that needs a path of its own lives in the framework's module, where the navigation is visible.
- The answer of a `Delivery` and of a dialog depends on the presenter's own flag, not on when the map changes. A presenter that implements `CubePresenter` without `AbstractPresenter` has no flag; `Delivery` and `Dialogs` take only an `AbstractCubePresenter`, so they are not affected.
- A view, a load or a presenter being released finds one composition whole: the old one before the commit, the new one after.
- `CubeApplication.navigate()` and the whole `CubeNavigation` class (`step`, `execute`, `interrupt`, its companion) leave the public API of 0.6.0, which has not been published.
- An application released while a navigation runs still gets that navigation's composition when it commits, as before. The presenters it had were flagged by the release, so their dialogs answer nothing; the off-turn scope is cancelled, so no load runs.
