# 0029. A failed navigation ends before what follows it, and no failure stops the application

- **Date:** 2026-12-01
- **Status:** Accepted; the way back is replaced by [0040](0040-a-failed-navigation-is-undone-not-walked-back.md) (no presenter is put back, so none asks for a navigation then); the rest stands

## Context

When a navigation fails, `CubeNavigation` puts back the presenters that were there, applying the source address to each. A presenter that is put back may itself ask for a navigation — the Store's guards do: the restricted area sends a signed-out user to the open one. Asked while the failed navigation was still ending, that navigation waited for it to end, and it could not end before the presenter returned: the application waited for itself for good, holding the lock of its actions. It happened when a session was lost while a screen opened, and when the Home failed to open right after a sign-in.

Two more ways to the same end:

- the limit of chained redirects threw an `AssertionError` after interrupting the navigation in progress; no navigation caught an `Error`, so the navigation slot was never given back and created presenters were never released — every later navigation waited;
- the Store's presenters ran in a coroutine scope with a plain `Job`: one failure in a coroutine started without a guard (the first navigation of an entry point, an address change, the navigation to the login after a lost session) cancelled the scope, and nothing ran in it again.

## Decision

- **A navigation asked for by a presenter that is being put back does not start then.** It answers `false`, and runs once the failed navigation has ended and given its slot back. The caller of the failed navigation still gets the original failure; a failure of the one that follows goes with it, suppressed, and that one gets no follow-up of its own. A cancelled navigation runs none.
- **The limit of redirects is checked before the navigation in progress is interrupted, and throws an `IllegalStateException`.**
- **Any `Throwable` from `applyParameters` rolls the navigation back** (one that was not interrupted — an interrupted one leaves the slot to the navigation that took it): presenters restored, created ones released, the slot given back; it is then thrown again.
- **In the Store, the presenters' scope has a `SupervisorJob` and a handler that shows the unexpected-error alert**, and a navigation the application starts on its own goes through `RootPresenter.launchNavigation`: it runs as an action of the application and shows a failure as the alert. Every entry point of a client application (Compose and native) starts its first navigation, and follows an address change, that way; the remote host navigates inside a client's message.

## Consequences

- A lost session during a navigation ends at the login, and a Home that fails after a sign-in leaves the login saying so; the application goes on answering.
- Code that caught `AssertionError` for the redirect limit must catch `IllegalStateException`.
- A navigation started with a bare `presenterScope.launch` does not run as an action of the application — it may navigate in the middle of one in progress; its failure still reaches the scope's handler, which shows the same alert.
