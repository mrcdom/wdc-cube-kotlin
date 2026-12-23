# 0084. An action's progress goes at once, with the address

- **Date:** 2026-12-23
- **Status:** Accepted; amends [0074](0074-what-an-action-changes-while-it-runs-goes-out-before-its-answer.md); amended by [0092](0092-only-the-presenters-code-waits-for-the-turn-when-the-host-writes.md): the address is read when the application publishes it, and a write counts the publications, in place of `doUpdateHistory` and `historyDirty`.

## Context

[0074](0074-what-an-action-changes-while-it-runs-goes-out-before-its-answer.md) let a remote session send what an action changes while it runs (its progress), as the Java framework does, but it differed from Java in three ways:

- the progress went only with the registry's sweep, every 50 ms;
- it never carried the address;
- no progress went while counted loads were on their way.

The second and third rules depend on each other. A navigation that starts counted loads builds its new screen before the data come, and the client holds such a screen while `pending` is true, but only when the message also carries `uri` ([0051](0051-a-remote-client-holds-a-navigation-until-its-loads-come.md), [0055](0055-a-load-the-screen-does-not-need-is-complementary.md)). Without the address, the client would draw that screen at once, empty, so 0074 sent no progress at all while loads were counted.

0074 explained the missing address by saying that a navigation publishes its address only at the end of its action. That is not what the code does. `CubeNavigation.commit` calls `app.updateHistory()` right after the navigation is accepted, before the effects of its commit run, as Java does. The progress write left the address out only because the writer skipped it on purpose.

In Java, a scope changed during a request triggers an immediate flush (`triggerImmediateFlush`, at most one every 16 ms). Every write publishes the address when it changed or a navigation was attempted, and says `pending` when counted loads are on their way. The user chose Java's behaviour for both frameworks.

Porting it showed two defects that Java has as well, and that its 50 ms sweep hid:

- **A navigation halfway reaches the client.** A navigation builds its screen in `applyParameters`, before it is accepted; its counted loads start only in the effects of its commit (`Delivery.start` waits for `afterCommit`). An immediate flush on the first change sends that screen with no `uri` and no `pending`. The client draws it at once, empty, and if the navigation then fails, the client sees a screen that the next message undoes.
- **Every address in a progress is a new entry in the browser's history.** An action that navigates twice, or a message with several events, leaves an entry for the place in between, and Back goes through it.

The user chose to fix both, in both frameworks.

## Decision

**A progress write is a message like any other, except for the derived fields.** It carries:

- the address, when it changed or a navigation was accepted or tried since the last message;
- `pending`, when counted loads are on their way;
- the id of the last request answered, never the one running (as in 0074).

It still leaves out the presenters' derived fields (`commitComputedState`), which the answer computes once the events are done. The rule "no progress while counted loads are on their way" goes away.

**No flush while a navigation is under way.** `CubeApplication.isNavigating` is true from the moment a navigation takes the slot until the effects of its commit ran, or its rollback ended. A flush that finds it true writes nothing and marks the session again, for the next sweep. That holds for a progress flush, and also for the sweep's flush when no message runs: an action the server starts off the turn of the messages (a sign-out of a user whose access ended) can navigate too. Once the navigation ends, the next write brings its screen with the address and, when it started counted loads, `pending`: the client holds it as it holds an answer. A navigation that fails sends nothing of what it undid. The progress of an action that does not navigate (the login's "loading") goes as before. The answer to a message is not a flush: it is written once the message's events, and any navigation they ran, are done.

**The progress goes out at once.** While a message's events run, a view marked dirty asks the registry to flush its session now (`RemoteApplicationRegistry.flushSoon`), on the registry's executor, at most once every 16 ms per session (`FLUSH_SOON_GAP_NANOS`). The immediate flush takes the session's mark the same way the sweep does, so what changed goes out in one of the two flushes, never in both. A change that comes sooner than 16 ms after the last immediate flush, while a navigation is under way, or while the registry is not flushing, goes out with the next sweep (50 ms) or with the answer.

**One entry in the browser's history per step of the user's.** Each request of the user's is a step: two clicks before an answer are two steps. Both bridges note, as a message arrives and before its answered requests are dropped, whether it came while a step was running (a request of the user's not yet answered) and whether it answers one (it ends that step). When the message is drawn (a hold may delay it), the step's first address that changes the page makes a new entry (`pushState`). The step's later addresses, a later progress or the answer, take the place of that entry (`replaceState`). An address that comes when no step runs is a new entry, as before. A socket that drops ends the step that ran: its request goes again, and the next step makes its own entry. The page's first address and the answer to a Back or Forward keep taking the place of the browser's entry.

**The address is read before the views are taken, and its flag before the address.** A progress write now reads the address while the action runs:

- `flush` reads the address before it takes the dirty views, as the answer does, so a failure to read it leaves every view dirty for the next write;
- `doUpdateHistory` clears `historyDirty` first, then reads and signs the address, and restores the flag if the read fails, so a navigation accepted during the read keeps its mark for the next write;
- `historyDirty` is volatile, because the action's thread sets it and a flush thread reads it.

## Consequences

- During a navigation that starts counted loads, the user sees the screen being left until the navigation is accepted, then the new screen held until its data come or a second passes, as the answer would hold it. The two frameworks send the same messages during an action, once Java takes the two fixes.
- The progress of a slow action appears as soon as it changes, not up to 50 ms later.
- A navigation that runs long in `applyParameters` (a slow load it awaits before it is accepted) shows no progress until it ends: what it changes there is the screen being built.
- A flush reads `isNavigating` once, before it writes. A navigation that takes the slot while a flush is already writing can have a field it has just changed go out in that write; the next message, written after the navigation, brings the screen whole. Closing this would need the navigation to wait for the writes, which the actions do not do.
- Something the server pushes with an address while a step of the user's runs (a load's answer that navigates) counts as part of that step, and takes the place of its entry.
- The address is read while the action runs, from presenters the action may be changing; Java does the same. `AbstractPresenter` calls `updateHistory()` after each action, so the answer republishes the address and corrects one read halfway.
- The wire does not change. The bridges already hold any message with `pending` and `uri`, whatever its request id; they now also replace the history entry of a step's later addresses.
- `ProgressFlushTest` covers the host:
  - with the registry flushing, an action's `loading` goes out under the last request answered, with the address it changed and without the derived fields, and the change asked for a flush at once (`lastFlushSoonNanos` moved);
  - while a counted load is on its way, the progress goes out with `pending: true`, and once the load is answered a flush says `pending: false`;
  - a real navigation (`flip`) that stops halfway in `applyParameters` sends no progress, and once it is accepted the progress brings its screen with `uri` and `pending`.

  - a navigation the server runs off the turn of the messages is not flushed halfway either, and once accepted it goes with `uri` and `pending`.

  The conformance fixtures cover the client, in both bridges:
  - `client/19-progress-address.json`: a step's progress address makes one entry, its later addresses and its answer take its place, and a later step and an address outside a step make new ones;
  - `client/20-progress-address-across-a-drop-and-two-steps.json`: a socket that drops ends the step that ran, and two clicks before an answer make two entries.

  All the client fixtures run in one Kotlin test; its Mocha timeout goes from 30 s to 120 s.

  No test times the immediate flush against the sweep: with the registry flushing, both reach the client, and a test that measured the difference would depend on the machine's speed.

### Where Kotlin still differs from Java

- Kotlin keeps its message lock for the whole message and lets only the flush through (0074). Java releases its lock while the events run.
- Java's `processingSubmit`, which allows the immediate flush, also covers the answer's own write; Kotlin's `dispatching` ends before the answer is written, which takes what is left anyway.
- Java's registry has a second, 10 ms gap for an immediate flush outside a request, but nothing calls it outside one; Kotlin has only the 16 ms gap.
- Java runs the work it starts off the turn of the requests under its host lock (`exclusively`), which its background flush only tries, so its flush never meets a navigation run that way. Kotlin's off-turn actions do not take the message lock; the flush checks `isNavigating` instead.

0074 also said that Java's flush writes no `requestId`. That is no longer true: Java's flush writes the last request run, as Kotlin's does.

### For the Java framework

- The progress waits while a navigation is under way, and the client makes one history entry per step, each request of the user's being one, and a dropped socket ending the step that ran: the two fixes above.
- Java's `doUpdateHistory` clears `historyDirty` only after it has set the fragment, and the flag is not volatile. Inside a request this does no harm, because the action's end marks the history again. A mark made with no later one, such as a navigation started off the turn of the actions during a background flush, can be lost. Clearing the flag first, as Kotlin now does, closes the gap.

## Alternatives considered

- **Keep 0074's rules** (sweep only, no address, nothing while loads are counted): this is simpler, but the user sees nothing during a navigation that loads, and the two frameworks send different messages.
- **Strict parity with Java**: the progress goes at once even halfway through a navigation. The user sees the new screen empty, or one a failure then undoes, and Back goes through the places an action passed by.
- **Send the address only with the answer, and let the client hold on `pending` alone**: the client cannot tell a navigation's screen from an action's progress without the address, and would hold the progress of an action that only loads more data.
- **A progress address always takes the place of the current entry**: the entry of the screen being left would be lost, and Back would skip it.
