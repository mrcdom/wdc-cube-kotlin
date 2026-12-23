# 0051. A remote client holds a navigation until its loads come, for at most a second

- **Date:** 2026-12-20
- **Status:** Accepted; ports the second part of decision 0044 of the Java framework to Kotlin. Builds on [0050](0050-a-load-runs-off-the-turn-of-the-actions.md); amended by [0055](0055-a-load-the-screen-does-not-need-is-complementary.md): the host sends `uri` only after it publishes the address again (as the Java host does), the client holds a message with `pending` and a `uri`, and the presenter leaves out a load that only completes the screen. Amended by [0084](0084-an-actions-progress-goes-at-once-with-the-address.md): the bridges hold any message with `pending` and a `uri`, whatever place it names, an action's progress included. Since 2026-12-21, a message that could not be built or sent leaves what the host said as it was: the consequence on a write that fails after saying `false` no longer holds, and the next message says it

## Context

Since [0050](0050-a-load-runs-off-the-turn-of-the-actions.md), a screen is shown before the data it loads off the turn. A remote client draws each message as it comes, so a navigation to the Store's Home first showed the panel saying its products were loading, and the products came in a message of their own a moment later. When the load is fast, the user sees the screen blink. Nothing in the protocol told the client whether more of the screen was on its way.

## Decision

**The host says when more is coming.** `CubeApplication` counts the calls of its deliveries that have not had their answer applied or dropped yet (`deliveriesPending`), and calls `deliveriesSettled()` when the count goes back to zero. A call counts from the moment it starts, which inside a navigation is when the navigation is accepted, before the host writes its answer. The remote host (`RemoteApplicationSupport`):

- writes `"pending": true` after `uri` in every message it sends while the count is above zero;
- writes `"pending": false` once, in the first message after the count is back to zero. When the client was told more is coming and no view changed, the flush sends a message without `scopes` that says it (`deliveriesSettled()` marks the session for the next flush);
- writes nothing about it otherwise, so a client that ignores the field sees the protocol as before.

An application with a remote host overrides `deliveriesSettled()` to call `remote.deliveriesSettled()`, as the Store's `RemoteRootPresenter` does. The message that says `true` checks the count again after recording that it said so, so an answer that comes in between still gets its `false`.

**The client holds a navigation.** Both bridges (`FlushRequestContext` in TypeScript, `RequestChannel` in Kotlin) hold a message that brings `pending: true` and a `uri` that names another place than the one the page shows, and draw nothing of it. They keep holding the messages that follow while those say `pending: true`. They draw all of them together, in order, when a message without `pending: true` comes, or when 1 second has gone by (`PENDING_HOLD_MS`, `HOLD_MS`), or when the socket fails or closes. While they hold, the page is told it is busy, as it is while a request waits for its answer (the Store's web views show a progress bar); the screen being left can still be clicked. A message for the place already shown is drawn at once, even with `pending: true`: what the user did there shows without waiting. What a message says of the requests and of the handshake is taken when it comes, not when it is drawn.

**A navigation is told by the place its `uri` names**, the address up to its `?`. The Kotlin host writes the current `uri` in every answer once it has one, changed or not, so a client that took any `uri` for a navigation would hold the answer to every click while a panel loads. The address also changes on the same screen: every action republishes it, and the Home's page of purchases is a parameter of it. Another page of purchases says `pending: true` and a new `uri`, and is drawn at once because its place is the same. The Java framework writes `uri` after a navigation is attempted or when the address changed, and its client holds any message with a `uri` and `pending`. The Java Store keeps the page of purchases out of the address, so there the question does not come up.

The conformance fixture `client/10-pending-navigation.json` runs on both bridges: a navigation held and drawn whole, an action on the same screen and another page of a list drawn at once. `PendingLoadsTest` covers the host.

## Consequences

- A navigation whose data comes within a second is drawn once, whole. A slower one shows the new screen after a second, with its panels loading, and the rest when it comes.
- The previous screen stays for up to a second after a click that navigates, shown as busy.
- A navigation that only changes the parameters of a place (one product to another) is not held.
- The count is per application, not per screen. A load still on its way on a screen being left keeps `pending: true` until its call returns: a later start, `cancel()` or a released presenter only makes its answer stale. The hold can then last the full second.
- A call that never returns keeps the count above zero, and every navigation after it is held the full second. An application's `startOffTurn` must run the call to its end unless the application is being released.
- The host records what it said when it writes the message. When the write fails after saying `false`, a client still holding draws on its next message without `pending: true`, when its socket closes, or at the latest after the second.
- Telling the client that nothing more is coming needs the application's `deliveriesSettled()` to call `remote.deliveriesSettled()`. Without it, the client may draw only after the second.
- The field is additive: the protocol version does not change, and a client of an earlier version draws each message as it comes.
- The native and Compose views do not need it: they read the scopes in process, and show the loading state of the panel.

## Alternatives considered

- **Hold the navigation's answer in the host until the loads are done.** The client gets one message, but a slow load holds the screen as a load in the turn did, which is what [0050](0050-a-load-runs-off-the-turn-of-the-actions.md) removed.
- **Send `uri` only after a navigation or a change of address, as the Java host does.** The client would not need to compare places for a click, but the Home's page of purchases is in the address here, so the answer to another page would still be held; and it changes a rule of the host that the clients already follow.
- **Hold with no limit.** A load that never answers would leave the old screen up for good.
