# 0041. An unexpected error is a toast, one per error

- **Date:** 2026-12-03
- **Status:** Accepted (amends [0022](0022-remote-alerts-in-the-users-language.md)); amended by [0053](0053-an-actions-failure-is-shown-by-the-text-of-its-code.md) (an action's failure is the toast's text of its code)

## Context

An unexpected error — an action that failed for a reason the screen does not handle — reached the user differently in each technology of the WDC Store:

- Compose showed a snackbar with an OK that cleared `RootScope.errorMessage`; the native web, a snackbar that cleared it when it closed; Android and iOS, a toast, after which the view took the message out of the scope by an action.
- The remote host did not use the root at all: `RemoteRootPresenter` sent the error to the browser's alert (code `-3`, [0022](0022-remote-alerts-in-the-users-language.md)), a box with an OK that stayed until dismissed — and both remote clients' root views, given an `errorMessage`, would have replaced the whole screen with it.

Two things were wrong with that. The views wrote to the scope to clear what they had shown, outside any action, so a dismissal could fall in the middle of a navigation and be undone with it ([0040](0040-a-failed-navigation-is-undone-not-walked-back.md)). And in Compose and the native web a message was shown while it was set, so the same error twice before the first was dismissed was shown once.

## Decision

**An unexpected error is a passing notice over the screen, one per error.** The action failed and nothing changed, so the screen stays as it was.

- **The root counts the errors:** `RootScope.errorSeq` goes up by one at each unexpected error, next to `errorMessage` (the message in the user's language: `error.unexpected`, or `error.unexpectedWithCause` with the cause's message). `RootPresenter.alertUnexpectedError` sets both; nothing else asks for a repaint.
- **Each view shows a toast when the count changes**, and ignores the root drawn again for another reason. The same message twice is two toasts. A view starts at the count it finds when it is made, so an error from before it is not shown again.
- **No view writes to the scope** to clear the notice: it goes by itself (a few seconds), or the user closes it, in the view.
- **Every technology does it the same way:** Compose a snackbar at the bottom, the native web and both remote clients an MUI snackbar at the top, Android and iOS a toast of their own. A new error takes the place of the one showing (Compose, the web) or follows it (Android, iOS): two errors are two shows, not two notices at once.
- **The remote host uses the root too.** `RemoteRootPresenter` no longer overrides `alertUnexpectedError`, and the Store's alert code `-3` is gone from the host and from both clients. The browser's alert keeps the framework's own codes (`-1` a text, `-2` an address not reached).
- **A screen that has its own place for messages says there what is its own**: the login says, in its own area, that the home failed to open after right credentials (the sign-in undone, code 8, the cause), and the cart its own errors.

## Consequences

- The views of every technology show the same thing for the same error, and none of them changes the scope to do it.
- A remote client no longer shows a box that waits for an OK for an unexpected error; the alert box stays for what the framework itself says (a text, an address not reached, a page out of date).
- A client older than this host still understands the alert codes it is sent and never gets `-3` again; but its root view, given an `errorMessage`, replaces the whole screen with it. Clients and host go out together.
- An unexpected error from a call refused because the session was lost shows nothing on a remote client now, as in the other technologies (the root's `alertUnexpectedError` only logs it): the user is on the way to the login, which says the session expired. The remote host used to alert it.
- `errorSeq` is counted without a lock: the application's actions and its presenters' scope are serial, so two errors at the same moment, which would count once, need something outside them.
- Tests: the root counts the same error twice (`UnexpectedErrorTest`); the remote host sends the message and the count in the root, never the stack trace, and not in the browser's alert (`UnexpectedErrorToastTest`); in the browser, both remote clients show the toast translated, in en-US and pt-BR, over the screen, and the same error twice as two toasts (`remote-toast.spec.ts`).

## Alternatives considered

- **Keep each technology's way**, fixing only the views that wrote to the scope: the remote clients would still stop the user with a box for an error that changed nothing.
- **A toast when the message changes**, without a count: the same error twice in a row would be shown once.
- **Clear the message in the presenter after a while**: a timer writing to the scope, which is what the views were doing, moved elsewhere.
