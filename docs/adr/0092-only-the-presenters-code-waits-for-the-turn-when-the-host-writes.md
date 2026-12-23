# 0092. Only the presenters' code waits for the turn when the host writes

- **Date:** 2026-12-23
- **Status:** Accepted; amends [0084](0084-an-actions-progress-goes-at-once-with-the-address.md)

## Context

What changes in a scope goes to the client as soon as it can, also while something is being carried out: that is how the business tells the user its status close to when it happens. The presentation never deals with concurrency for it. What arrives from outside (the answer of a `Delivery`, an action the server starts) is scheduled to run in a turn of the actions.

Before it writes, the remote host computes the presenters' derived fields (`commitComputedState`), so that what they change goes in the same message. That is the presenters' code, and it must not run beside an action. [ADR 0087](0087-the-handshake-carries-no-ping.md) made sure of it by writing every answer in the turn of the actions: the answer to a message, the answer to a handshake on a started session, and a screen the registry flushes outside a message. So while an action no message started held the turn, the client heard nothing until it ended. A keep-alive waited, a reconnection waited for its handshake's answer, and a status the action set went late.

The Java framework got the same guarantee in another way (its ADR 0071). Only the derived fields go to the turn, through a try that does not wait. The write goes at once. Reading the scopes to write them is the host's work, not the presentation's.

## Decision

- **A write runs in the turn when the turn is free, and goes at once when it is not.** Each write of the host (the answer to a message once its events ran, the answer to a handshake, the registry's flush outside a message) tries the turn without waiting (`CubeApplication.tryRunAction`).
  - With the turn, it computes the presenters' derived fields first, and what they change goes in it.
  - When an action holds the turn (the answer of a `Delivery`, an action the server started), it goes without them. The host marks them as owed (`computedDue`) and asks the registry for another flush. The first write that gets the turn computes them.
- **The address is read when the application publishes it.** Reading it calls each presenter's `publishParameters`, which is presenter code too. `RemoteApplicationSupport.updateHistory()` now reads and signs the address at once. The application calls it at the end of an action and of a navigation's commit or rollback, in the turn. The session's first navigation runs in a turn too, as Java's does. A write takes the address that was read and never reads it itself, and it counts the publications (`publications`): a write off the turn never takes one made while it was written as sent. An address that cannot be read is logged, and the one before stays. The action or navigation that published it no longer sees that failure.
- **A navigation still holds the screen back.** While a navigation is under way (`CubeApplication.isNavigating`), the flush writes nothing ([ADR 0084](0084-an-actions-progress-goes-at-once-with-the-address.md)). An answer written then goes without the screen: no views, no views released, no list of the live ones, no address. The host asks for a flush after it.
- **A message built while a navigation starts does not go.** The new `CubeApplication.navigationsStarted` counts the navigations that have started. The host reads it before it checks that no navigation is under way, and again before it sends the message. If a navigation started in between, even one that already ended, the message does not go: what it held is owed again, and the host asks for a flush. An answer then goes again without the screen, since the client waits for it. `FailedAnswerTest.aMessageBuiltWhileANavigationStarted_doesNotGo_andItsViewsGoAgainWhole` checks it.
- **The progress of a message's own events** still goes without the derived fields, as before ([ADR 0074](0074-what-an-action-changes-while-it-runs-goes-out-before-its-answer.md)).
- **The lock order of a handshake does not change.** The dispatcher takes the session's message lock inside its connection's lock, and the answer goes out after it lets go of that lock. Java takes the write lock there too. Kotlin does not need it: without the message lock, a flush writes only while a message's events run.

## Consequences

- No presenter code runs beside an action because a write was made. The derived fields are checked by `FlushTest.aChangeMadeByAnActionNoMessageStarted_goesAtOnce_andThePresentersCodeWaitsForTheAction`, which also checks that what they change reaches the client once they are computed. For `publishParameters` there is no test: the write path no longer calls it.
- A navigation's commit reads the address before the effects that wait for it ([ADR 0042](0042-what-a-failed-navigation-cannot-undo-waits-for-its-commit.md)). An effect that changes what `publishParameters` reads is published by the end of the action that ran the navigation. No effect of the Store changes the address.
- A write made with the turn free holds it until the message is sent, socket included, as with ADR 0087: a slow socket delays the session's actions.
- A keep-alive and a reconnection are answered while an action outside a message runs (`RemoteProtocolTest.aKeepAlive_duringAnActionOutsideARequest_isAnsweredAtOnce`, `DispatcherHandshakeTest.aReconnectionDuringAnActionOutsideAMessage_isAnsweredAtOnce_andHoldsBackNoTakeover`). A message with events still waits for the turn to run them; its answer, once they ran, does not.
- A write made while an action holds the turn may show a derived field that is not up to date for a moment, such as the cart's count. The first write that gets the turn fixes it. Actions that follow one another with no gap can put that write off until the application is quiet.
- While the derived fields are owed, each tick of the registry tries the turn again.
- The host reads the scopes while an action may be writing them, as a progress already did. A read that fails is a failed write: what it held is owed again, whole.
- The handshake still waits inside the connection's lock for a message that is running, in both frameworks. A takeover would wait for that message anyway.
- For Java: read the address when it is published, not when a message is written; check a count of the navigations before and after building a message; and leave the views released, the list of the live ones and the address out of an answer written during a navigation.

## Alternatives considered

- **Every write waits for the turn (ADR 0087).** No write would show an action halfway, but a status the business sets during a long action would reach the client only at its end.
- **Only the derived fields go to the turn, and the rest of the write is made off it, as Java's ADR 0071 does.** `publishParameters` would then run beside an action, and a navigation could start between the host's check and its write.
