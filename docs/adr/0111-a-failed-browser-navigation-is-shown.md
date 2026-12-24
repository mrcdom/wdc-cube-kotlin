# 0111. A failed browser navigation is shown

- **Date:** 2026-12-24
- **Status:** Accepted

## Context

A review of 2026-12-24 found:

- A navigation the remote page asks for, at its start (event `-1`) or when the browser moves through its history (`-2`), that failed only went to the log as a warning (`RemoteBrowserPresenter.start`, `goTo`). The page could stay blank, or on the screen it was leaving, without a word. The same failure in a local view, or in any other event of a remote one, shows the alert of an unexpected error.
- A few details of the remote bridges and host:
  - the TypeScript bridge's storage warned under `[storage]`, where every other message of the bridges begins `Remote bridge:`;
  - a failure to ask the host for a session id went to the unexpected-error report, though it is a network failure that the bridge answers by asking again;
  - the encrypted local storage kept its IndexedDB connection open after reading its key, which blocks a later version of the database from opening;
  - the WebSocket controller caught `Throwable` around a message, so it swallowed a JVM `Error` too;
  - the React binding of a released view failed with `Missing View Scope for id(…)`, which does not say why.
- The TypeScript bridge had no test for the key wait's limit, the outcome of `completeHandshake`, a hello that could not be sent, two tabs that start at once, a page that stops in the middle of a reconnection, or a view the host released.

## Decision

- **A failed browser navigation is shown as a failed event is**: by the application's `alertUnexpectedError`, which a remote application usually hands to the browser's alert (`remote.browser.alertUnexpectedError`) and the Store shows as its error toast. The history move (`goTo`) lets its failure reach the event's guard (`onActionFailure`, then `alertUnexpectedError`). The start catches it, calls `app.alertUnexpectedError` itself, and draws the page's views in a `finally`, so the page shows what it has and the error. A navigation that fails before its commit is undone by its journal; one that fails after it stands, as any navigation does.
- The navigation of the message a session is made from keeps its own path: a session that cannot start is not kept (an error in the log and close code 1011), and the page connects again to make it.
- The details:
  - the storage's warning begins `Remote bridge:`, in both bridges;
  - a failure to get a session id is a warning (`Remote bridge: could not get a session id`), and the bridge asks again, as it does on any other answer that carries no id;
  - the encrypted local storage closes the database on every outcome: the key read, made, or taken from the page that made it first, a failure, and the wait's limit;
  - the controller catches `Exception`;
  - the React binding says `No scope for the view <vsid>: the host released it`.
- `KEY_TIMEOUT_MS` is exported, for the test of the key wait.

## Consequences

- A page whose start or history move fails on a session that exists (a reload of the same tab while its session lives, a move through the history) shows the error, never a silent blank screen. A new page's first navigation is the session's own: if it fails, the page gets close code 1011 and connects again, waiting longer each time, and shows that it is reconnecting.
- `FailedBrowserNavigationTest` (in `framework-cube-remote-backend`) covers a start and a history move that fail, and fails on the old presenter. The TypeScript bridge's tests cover the key wait's limit, `completeHandshake` returning `true` for the current handshake and `false` for a late one, a hello that could not be sent, two tabs that start at once, a page stopped in the middle of a reconnection, and a view the host released; the React binding's test checks that its message says the view was released.
- [0108](0108-a-presenters-slot-is-required.md) said a remote browser's start or history event only logged a warning; it now shows the alert.
