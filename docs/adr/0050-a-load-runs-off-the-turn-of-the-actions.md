# 0050. A load runs off the turn of the actions, and its answer comes in a turn of its own

- **Date:** 2026-12-20
- **Status:** Accepted (the remote client's notice that more is coming is a decision of its own, [0051](0051-a-remote-client-holds-a-navigation-until-its-loads-come.md)). Builds on [0042](0042-what-a-failed-navigation-cannot-undo-waits-for-its-commit.md); amended by [0055](0055-a-load-the-screen-does-not-need-is-complementary.md): a complementary load is not counted among the pending ones; and by [0064](0064-a-navigation-walks-the-whole-path-and-the-presenters-change-at-once.md): a presenter is known to be released by its own flag (`AbstractPresenter.isReleased`), not by its absence from the live ones; and by [0131](0131-a-load-reports-how-far-it-got.md): a load can report how far it got (`Delivery.reporting`); amended by [0171](0171-the-presenters-run-the-actions-and-the-repository-keeps-the-images.md): `StoreActionCalls` is gone, and a presenter runs an action itself (`app.actions.run`); amended by [0201](0201-a-failed-navigation-leaves-a-load-on-its-way.md) (a start or a cancel in a navigation takes effect once it is accepted)

## Context

The actions of one application run one at a time (`CubeApplication.runAction`). A presenter that loaded from the server did it inside its action or its navigation, holding the turn. While the WDC Store's Home loaded its products and a page of purchases, a click, Back or another page waited, and a remote client got nothing until all of it was done. Doing it right by hand took three things every time ([0042](0042-what-a-failed-navigation-cannot-undo-waits-for-its-commit.md)):

- start the load only once the navigation is accepted (`afterCommit`);
- keep a token, so that only the last load's answer is shown;
- not show an answer to a presenter already let go of.

## Decision

**A `Delivery` is a call off the turn, with its answer in a turn of its own.** `framework-cube` has `Delivery<T>`. A place's presenter makes it once, in a field, with what to do with the answer and with a failure (`delivery(failed) { done }`). It then starts it as often as the screen needs (`purchasesLoad.start { app.fetchPurchases(page, size) }`). The call suspends on its I/O without the turn. Its answer then waits for the turn, as an action does, and runs guarded, as an action does: an unhandled failure reaches `onActionFailure`, and the address is republished. A start:

- inside a navigation, waits for the navigation to be accepted (`afterCommit`), so a failed navigation starts nothing;
- makes the answers of the earlier starts of the same delivery stale, with a counter that only goes up: the page asked last is shown, not the one that came last. `cancel()` does the same without starting;
- has no answer applied once its presenter is released, that is, once it is no longer among the application's live presenters.

`failed` is optional. By default a failure goes on as an action's would. What the call needs of the screen is read when it is started, not inside the call, because the call runs while the actions change the screen.

**At most four calls of one application run at once** (`CubeApplication.MAX_DELIVERIES_RUNNING`, a `Semaphore`). The others wait off the turn.

**The application decides where a call runs** (`startOffTurn`).

- By default, a coroutine of the application's own on `Dispatchers.Default`. `release()` cancels it, and a start after that runs nothing.
- The Store's `RootPresenter` runs it on `presenterScope`, where its presenters run. Its clients reach the server over HTTP, so the call gives up the thread at each suspension.
- The Store's remote host (`RemoteRootPresenter`) runs it on `Dispatchers.IO`, in a scope cancelled with the page. There the server's actions run in-process and block on the database, and on `presenterScope` they would hold its one thread.
- The Store's test application (`RootPresenterMock`) runs it at once: `Dispatchers.Unconfined` with `CoroutineStart.UNDISPATCHED`. There the server's actions run in-process and do not really suspend, so the call is done before `startOffTurn` returns. Its answer then waits for the turn: inside an action, it is applied as the action gives the turn back. A navigation flipped outside an action holds no turn, so there the answer is applied within the navigation's commit. Either way, the tests see the data when the navigation returns. A test runner that really suspends would lose that.

There is no second hook for hosts whose views belong to a UI thread or lock: the coroutine's dispatcher is that choice.

The Store's Home loads its products and its pages of purchases this way.

## Consequences

- A slow load of the Home's panels no longer holds the other actions of the screen, nor the end of a navigation. Restoring the saved cart still reads its products in the turn: the cart must be whole before the screen can take an action on it.
- The rules of [0042](0042-what-a-failed-navigation-cannot-undo-waits-for-its-commit.md) for a load come in one call instead of being written in every presenter.
- An answer can come after the user did something else: what `done` reads of the screen is the screen as it is then.
- A screen is shown before its data. Until the products come, every view of the panel shows that they are loading. Before, the Home was shown only once its products were in. The native Android and iOS panels used to show "No products available" for a list not there yet, and now tell it apart from an empty one. [0051](0051-a-remote-client-holds-a-navigation-until-its-loads-come.md) tells a remote client to hold the screen until the data comes.
- The call runs outside the turn, so what it changes besides its answer must be safe there. The Store's calls may renew the session. The renewal takes a lock of its own (`StoreSession.renew`), and what it changes of the user's state (their roles, or forgetting them when the session is lost) now happens in a turn (`runAction` in `StoreActionCalls.call`), whoever calls.
- A start bumps the token at once, before the navigation that asked for it is accepted. A navigation that fails after starting a load leaves the earlier load's answer stale, with no new one: the panel keeps what it showed.
- When the page of purchases asked for is past the end, the answer shows the last one, and republishing the address writes that page after the one asked for. On the web, that is one more entry in the browser's history.

## Alternatives considered

- **Load in the turn, as before.** It is the simplest, but a slow server holds every action of the screen.
- **A coroutine launched by hand in each presenter.** It leaves the token, the release and the commit to every caller.
- **Show the loading state in the scopes only** (a `loading` field per panel). The screen can show it, but a remote client cannot tell a navigation whose data is coming from one that is done.
