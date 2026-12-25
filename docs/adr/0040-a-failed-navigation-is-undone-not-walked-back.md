# 0040. A failed navigation is undone, not walked back

- **Date:** 2026-12-03
- **Status:** Accepted (amends [0029](0029-a-failed-navigation-ends-before-what-follows-it.md)); amended by [0042](0042-what-a-failed-navigation-cannot-undo-waits-for-its-commit.md) and [0072](0072-the-root-of-the-place-tree-is-a-presenter.md) (the root is a presenter, so the navigation no longer binds the application's own scope when it starts) and [0101](0101-a-dialogs-answer-is-guarded-and-the-journal-ends-at-the-commit.md) (the journal ends where the commit starts)

## Context

The Cube promises that a failure while a composition is built reaches the caller with the composition from before. Until now, the way back walked the places again: `CubeNavigation` applied the source address to the application and to each presenter that had been there (`applyParameters(sourceIntent, false, …)`), and released the ones it had created.

Walking the places again runs again the rules that depend on data, and those may lead elsewhere. A guard is the plain case: with the session lost during the navigation that failed, the restricted area, applied again, sends the user out. [0029](0029-a-failed-navigation-ends-before-what-follows-it.md) treated the symptom — a navigation asked for while presenters were put back did not start then and ran once afterwards, with rules for a follow-up that fails too. The cause stayed: the way back was another navigation, and could go wrong as one.

## Decision

**A failed navigation is undone from a journal of the scope fields; no `applyParameters` runs on the way back.**

- **Every presenter has a scope.** `PresenterBase.scope` is required, and never null: a presenter is made with it (`AbstractCubePresenter<App, CartScope>(app, CartScope())`, typed). A presenter that shows nothing of its own — the Store's guards — has an `EmptyScope`, a class of the framework with no fields.
- **Every scope belongs to its application.** A presenter receives the application and its scope when it is made, and its constructor binds the scope to the application; the application binds its own scope (the root presenter's) when a navigation starts; the navigation binds the scope of a presenter that implements `CubePresenter` itself when it creates it; and a scope put in a field of a bound one — a segment, a row — is bound with it. A scope no presenter bound and that is not yet in a field of a bound one (a segment kept in a field of the presenter, set into the scope later) is not recorded: set a segment into its field before changing it.
- **The journal lives in the navigation** (`ScopeJournal`): each navigation has one, and a redirect takes over the journal of the navigation it interrupts, so a failure goes back to before the first of the chain. While a navigation runs, each scope field of its application that changes keeps there the value it had first: the field reaches the journal through its scope's application, whose current navigation it is.
- **On failure** — any `Throwable`, in a navigation that was not interrupted —: the presenters it created are released (leaves first; what their release changes is undone too), each field gets its first value back, in the reverse order of their first changes, the slot is given back, and the failure is thrown to the caller.
- **A field given back a value equal to its current one asks for no repaint**, as an assignment would not.
- **What fails on the way back does not keep the slot**: a release, the undo or the history that fails goes with the original failure, suppressed, and the slot is given back. **A failure once the commit started** (the release of the presenters left out, the history) **undoes nothing**: the new composition stands, the slot is given back, and that failure is thrown.
- **The slot does not run again**: what it composed is in the fields of the parent's scope.
- The limit of redirects is checked before the navigation in progress is interrupted, and throws `IllegalStateException`, as before.
- **Gone:** the follow-up of a navigation asked for while restoring, and the `Restoring` mark of the coroutine context. The rest of 0029 stands — any `Throwable` rolls a navigation back, the Store's presenters' scope and `launchNavigation`.

**Contract that comes with it:** what a navigation changes in a presenter it reuses, and what a slot does, has to be in a scope field, because only those are undone. In the Store the receipt kept the purchase it showed in a private field; the purchase id now travels in the receipt itself, in the scope (`ReceiptForm.purchaseId`). A change made inside an object already assigned (an element added to a list in place) is not undone either: assign a new value, as the scopes already ask.

**State outside the scopes is the action's to put right.** An action that changes something outside the scopes and then navigates — the user signed in, the cart, what is kept between runs — is not given it back by the journal. In the Store: the login checks the credentials apart from the way to the home, and when the home fails to open — whatever it fails with, an `Error` or a cancellation too — it undoes the sign-in (the server revokes the session, the user is forgotten here and between runs) and says why on the login itself; the cart syncs its rows with the cart before it goes to the home on removing its last item.

## Consequences

- A navigation that fails leaves the application's scopes as they were before it, whatever the guards would now decide; a Home that fails right after a sign-in leaves the login as it was, with nobody signed in, and saying why.
- No presenter runs on the way back, so no presenter's failure there needs to go with the original one.
- A field does not know who changes it: a change made to the application's scopes during a navigation by something else than the navigation is recorded and undone with it. The application's actions run one at a time, so this is something else than an action. In the Store, the timer that clears the cart's alert runs as an action (`RootPresenter.launchAction`), and the remote host applies what a client typed as an action (`RemoteApplicationSupport`, before the events of the message). Changes a view makes to a scope without an action (the login's text fields in Compose, the native web login setting its fields before it calls `onEnter`) can still fall in a navigation and be undone. (Dismissing the root's alert was one, until the unexpected error became a toast the views never clear, [0041](0041-an-unexpected-error-is-a-counted-toast.md).) The journal itself is safe to write from another thread (a compare-and-set list; the application's current navigation and a scope's application are volatile).
- A class that implements `CubePresenter` or `PresenterBase` directly declares its `scope` (an `EmptyScope` when it shows nothing); a root presenter's is bound when a navigation starts.
- A change to the scopes of another application, even while this one navigates (two remote sessions on one host), is not recorded: a field goes to the journal of its own application's navigation.
- The tests have the cases: no guard runs on the way back; a reused presenter's field goes back and is redrawn; a value given back equal to the current one asks for no redraw; a failure after a redirect goes back to before the first navigation of the chain; the scopes inside a scope, the rows included, get their values back; an `Error` undoes the navigation and gives the slot back; redirects without end stop; after a navigation that went through, nothing is left to undo; a change to another application's scope is not undone; a Home that fails after a sign-in undoes the sign-in.

## Alternatives considered

- **Keep walking back, with the follow-up of 0029:** the way back stays a navigation, with the rules of a navigation, and a guard can still lead it elsewhere.
- **A journal in a thread-local, written by each change** (as in a synchronous engine): the presenters' coroutines may resume on another thread, and a field's setter is not `suspend`, so it cannot read the coroutine context of the navigation either.
- **A copy of every scope field when the navigation starts:** the same undo, but it walks every scope of the application on every navigation, changed or not. Implemented first and replaced, at the owner's suggestion, by a journal written by each change, reached through the scope's application.
