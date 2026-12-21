# 0055. A load the screen does not need is complementary

- **Date:** 2026-12-21
- **Status:** Accepted; amended by [0056](0056-what-the-application-keeps-on-the-client.md) (the answer to a session's first handshake carries only the key and the version). Amends [0050](0050-a-load-runs-off-the-turn-of-the-actions.md) (which loads count among the pending ones) and [0051](0051-a-remote-client-holds-a-navigation-until-its-loads-come.md) (when the host sends the address, and which messages a remote client holds); follows decision 0053 of the Java framework, which its maintainers suggested for this one in their answer to a report of ours, and the Java host's rule for the address

## Context

A load runs off the turn of the actions ([0050](0050-a-load-runs-off-the-turn-of-the-actions.md)). While any is on its way, the remote host says so in its messages (`"pending": true`), and a client holds a navigation's message, up to a second, so that the new screen arrives with its data instead of empty ([0051](0051-a-remote-client-holds-a-navigation-until-its-loads-come.md)). The Kotlin host sent the address (`uri`) in every message, so the client told a navigation by the address: a message whose place (the `uri` up to its `?`) was not the one shown was held; one on the place shown was drawn at once, even when it said more was coming.

Every load counted. On the way back to the Home, its navigation was held for the purchase history, which it reloads there, though the history only completes the screen. And the rule judged by the shape of the address, not by what the screen needs: a change of parameters on one place may need its data, and a change of place may not. Whether a screen needs a load is known to the presenter that starts it, not to the client.

The Java framework kept its own rule and added a way for the presenter to leave a load out (its decision 0053). Its host sends the address only in the first message after the address was published again — which a navigation, an action, an event and a load's answer each do — and in one whose address changed. Its client holds a message with `"pending": true` and a `uri`. Its keep-alive is a bare ping, whose answer carries neither.

## Decision

**The presenter says which loads complete the screen.** A `Delivery` marked `.complementary()` where it is made (`delivery<Page> { … }.complementary()`) is not counted among the pending loads (`CubeApplication.deliveriesPending`): it does not make the host say `"pending": true`, and its answer goes as any change does. Every other load is counted, as before. In the Store, the Home's purchase history is complementary; its products are not.

**A complementary load starts as any other.** It starts once the navigation that asked for it is accepted (`afterCommit`), so a navigation that fails loads nothing; a later start makes the earlier answers stale; a released presenter gets none.

**The host sends the address as the Java one does.** `RemoteApplicationSupport` writes `uri` in the first message after it published the address again (`doUpdateHistory`, after `updateHistory()`: the end of a navigation, of a guarded action, of a load's answer), in one whose address differs from the last one sent, and in the answer to a handshake, so that a new connection is told it. What it sent is recorded once the message is written to the socket.

**The keep-alive publishes nothing.** The bridges' keep-alive is event 2 of the browser's view; `RemoteBrowserPresenter` handles it as a plain event (`onEvent`), not as a guarded action, so it does not publish the address again. Its answer carries no `uri`, unless an address published before had not gone out yet (a message that had nothing else to say, a write that failed): then the keep-alive's answer is the one that brings it.

**The client holds a message with `"pending": true` and a `uri`.** Both bridges (`FlushRequestContext` in TypeScript, `RequestChannel` in Kotlin) hold it, with the ones after it, until one does not say `pending: true`, 1 second goes by, or the socket fails or closes. They no longer compare the place. A message that says `pending: true` without a `uri` is drawn at once.

## Consequences

- The hold is decided where what the screen needs is known, and both frameworks hold on the same two fields.
- The Home is drawn as soon as its products come, without waiting for the purchase history; on the way back to it, nothing holds its navigation.
- A screen drawn before a complementary load answers shows what it has until then: its view draws that state as any other.
- An action on a screen whose counted load is still on its way is held with it, up to a second, and the page stays busy meanwhile; so are a reload's and a reconnection's answer on the Home while its products load. A keep-alive never starts a hold, so the page does not turn busy when it comes back into view; one that comes while a hold is running waits with it, as any message does.
- A load's answer publishes the address, so the push that carries it brings `uri`: while another counted load is still on its way, it says `pending: true` too and is held, up to a second. The same holds in the Java framework.
- The purchase reloads the Home's products, a counted load, before going to the receipt: the receipt is held up to a second for them, as it was under [0051](0051-a-remote-client-holds-a-navigation-until-its-loads-come.md). Whether that load is complementary is the Home's to decide, apart from this one.
- What remains different from the Java framework is in the shape of the messages, not in the rule: the Kotlin handshake's answer itself carries the address, the views and `pending`, where the Java one carries only the key and the version and the next message brings the rest; the Java host sends a message for a published address alone, where the Kotlin one waits for the next message that has something else to say; and the Kotlin host republishes the address from guarded actions, navigations and `safeGo`, where the Java one also does it after every scope event.
- The protocol's version does not change: `uri` and `pending` mean what they meant, and a client from before draws a message without `uri` with the address it has. The conformance fixture `client/10-pending-navigation.json` holds a pending message on the same screen, draws at once one without `pending` and one with `pending` but no `uri`, on both bridges; `PendingLoadsTest` checks that the host sends the address after it is published and after a handshake, not in the keep-alive's answer, and that a complementary load alone says nothing.

## Alternatives considered

- **Keep holding only when the place changes** ([0051](0051-a-remote-client-holds-a-navigation-until-its-loads-come.md)): it decides by the shape of the address, not by what the screen needs, and it differs from the Java framework.
- **Keep the address in every message and hold when the whole `uri` differs from the one shown**: the host would not change, but a navigation to the address already shown would never be held, and the signal would differ from the Java one.
- **Hold every message that says `pending`**, with the address in every one: a keep-alive or a push would hold the screen and turn the page busy while the user did nothing.
- **Send the keep-alive as a bare ping, as the Java client does**: a change of both bridges' messages, where binding the event without the guard gives the same answer.
- **Start the complementary load in a step after the navigation**, outside `Delivery`: the presenter would have to find that step and keep the guards (accepted navigation, stale answers, released presenter) by hand.
