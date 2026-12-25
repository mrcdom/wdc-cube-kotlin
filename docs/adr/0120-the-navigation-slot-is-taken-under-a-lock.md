# 0120. The navigation slot is taken under a lock

- **Date:** 2026-12-24
- **Status:** Accepted; the rule for a probe's trial is replaced by [ADR 0125](0125-a-trial-ends-nothing-and-a-call-counts-before-the-release.md)

## Context

A review of 2026-12-24 found, in the core:

- The navigation slot (the navigation running, what waits for it to end, the request waiting behind it) was read and written without a lock. A navigation checked that the slot was free and then took it, in two steps. Today every navigation runs inside an action, and the WDC Store runs on a dispatcher of one thread, so two never met; but the framework neither said nor enforced that, and `flip` can be called from any thread.
- A probe's trial (`UndoProbe`) ends by being undone on purpose, through the same path as a failure. That path told whoever waited for the slot that the navigation failed, and the waiting request gave up.
- `release()` cancelled a call's coroutine as a whole, so it could also cancel an answer already being applied.
- The listeners told of a presenter released were walked as a live list, which a listener added meanwhile changes.
- The query-string parser added a repeated value to the list the intent held, cast to a mutable list: an intent holding the name as an array, or as a list that cannot change, broke it.
- `Defer` kept its actions in a plain list.

## Decision

- **The slot is taken under a lock.** Checking and taking the slot, a redirect taking the place of the current navigation, the request waiting behind it, and the end of a navigation each run in a short section under one lock (a spin over an atomic flag: the sections are a few assignments and never suspend, so common code needs no platform lock). Two navigations asked for at once from different threads cannot both take the slot; the waiting request takes it in the same section that finds it free.
- **An undone trial is no failure for whoever waits**: the navigation that waits goes on once the trial is undone.
- **`release()` stops the call, not its answer.** A call leaves the calls `release()` cancels once it returns, and its answer runs in a context no cancellation reaches, whichever scope the call was launched in (the default one too, which `release()` cancels): an answer is dropped if the application was released before it began, and otherwise runs, its guard dropping it for a released presenter as before.
- **The listener lists are replaced whole** when one is added, and walked as they were when the walk began.
- **The parser gathers the values of each name and puts them once**, after whatever the intent held: a single value, a list, any other iterable or an array.
- **`Defer` is safe to push to from any thread**: its list is replaced whole by compare-and-set.

## Consequences

- Two navigations cannot both take the slot, whichever threads ask for them. That is all the lock gives: what a navigation does once it holds the slot (its journal, its effects, the presenters it makes) and what an action changes are still serialized by the turn of the actions, not by this lock, so changing state off the turn stays unserialized, as before. The WDC Store's single-thread dispatcher remains its choice.
- The lock is not reentrant: a section that called out of the application could hang. No section does.
- `NavigationSlotTest` (eight threads at once, 300 rounds), `UndoProbeTest.aRequestThatWaitsWhileATrialRuns_goesOnAfterTheNavigationThatFollowsIt` (which fails without the change), `QueryStringParserTest` (a name already held, as a value, a list, an array; 500 repeated values) and `DeferTest.actionsPushedFromManyThreads_allRun` cover it.
