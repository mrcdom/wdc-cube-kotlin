# 0128. A child presenter takes care of a piece with state of its own

- **Date:** 2026-12-25
- **Status:** Accepted

## Context

There are two ways to compose a screen ([architecture-cube.md](../architecture-cube.md#segments)):

- **A segment** is a smaller scope that its owner fills, held in one of the owner's fields; the owner binds its events.
- **A place with a slot** is a destination of its own, which changes the address and the face.

A screen often holds pieces that are neither:

- a picker that several screens host;
- a tab with a load of its own;
- a card of a dashboard;
- a section of a settings page;
- a form with lookups of its own.

Each of them has its own state, its own loads and dialogs, and a lifecycle. Switching tabs must not change the face, so a place does not fit. As segments, every tab's fields, loads and rules would sit in the owner: a record with seven tabs would hold seven tabs' worth of state.

## Decision

- **`ChildPresenter<A, O, S>`** (`framework-cube`) is a presenter with no place, made by its owner. The owner is any `AbstractPresenter` of the application: the presenter of a place, or another child. A child extends `AbstractPresenter`, so it has its own scope, events, actions, `Delivery`s and dialogs, each guarded as any presenter's.
- **The owner shows the child and decides which children exist.** It puts the child's scope in a field of its own (`scope.tab = child.scope`). Its `applyParameters` and `publishParameters` hand each child its part; nothing is delegated by the framework.
- **A child is released with its owner, its own children first, last made first,** whoever releases the owner: a navigation, the application's `release()`, its own owner, or the undo of a failed navigation. A released child runs nothing it bound, gets no answer, and its dialogs go away.
- **The owner lets a child go earlier with `releaseChild(child)`.** Inside a navigation this waits for the commit (`afterCommit`), so a navigation that fails finds the child alive. Outside one, it happens at once. It is not `child.release()`, because `release()` is the hook a presenter overrides to free what it holds; calling it would not mark the child released. A child of another presenter is refused (`IllegalArgumentException`).
- **The undo of a failed navigation releases the children it made**, before the fields get their values back (`ScopeJournal`). The owners' lists of children are then those from before the navigation.
- **An owner that keeps a child in a field of its own may find it released.** That happens after a failed navigation that made it. The owner checks `isReleased` and makes the child again. Children that live as long as the screen are made in the owner's constructor and never meet this case. The undo probe reads a field that holds a released child as one that holds none, and pictures each child as it pictures a presenter, so a child's state changed outside its scope is reported too.
- **Derived state is computed for the children first.** Each child computes with its own children first, then the owner computes, so an owner that sums up what its children computed finds it done.
- **No child under a released owner:** making one fails with `IllegalStateException`.
- **A presenter with no children pays nothing for them.** The list is made with the first child; until then, computing and listing the children take no lock and copy nothing, and a release takes the presenter's lock only to mark it released.

## Consequences

- A screen is made of its place's presenter, segments it fills, and children with state of their own; places and segments stay as they were.
- `ChildPresenterTest` (JVM, since it uses the undo probe) covers:
  - the release with the owner, through a navigation and through the application;
  - the early release, at once and after the commit;
  - the refusal of a child under a released owner, and of another presenter's child;
  - the guarding of a released child's actions, answers and dialogs;
  - a failed navigation, with the undo probe exact;
  - the order of derived state.
- The listeners of a released presenter take any presenter (`PresenterBase`): `Dialogs` drops a child's dialogs too.
- Every `AbstractPresenter` now leaves through one path, which marks it released, lets its events go, releases its children, runs its `release()` and tells the application; the navigation and the application's release both use it. A `CubePresenter` that is no `AbstractPresenter` is released as before.
