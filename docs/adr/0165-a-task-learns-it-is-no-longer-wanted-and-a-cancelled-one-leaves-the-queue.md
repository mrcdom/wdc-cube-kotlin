# 0165. A task learns it is no longer wanted, and a cancelled one leaves the queue

- **Date:** 2026-12-30
- **Status:** Accepted. Amends [0146](0146-a-long-action-reports-how-far-it-got-to-its-caller.md) (the close of the tasks, when a runner asks for one, the wait of a refused look) and [0140](0140-the-background-work-gets-its-scheduler.md) (a cancelled task). Amended by [0199](0199-an-answer-that-fails-fails-the-action-it-waited-for.md) (a failed answer that waited for the turn is thrown by the action). Amended by [0200](0200-a-failure-no-action-can-throw-fails-the-test.md): a failure no action can throw is left uncaught, not kept for the next call.

## Context

Five gaps in the background work, each found where the code did less than its decision said:

- `ApiTasks.close()` cancelled the coroutines of the tasks still running and waited for them. An implementation that waits where it cannot be cancelled, such as a JDBC loop on its virtual thread, checks `ProgressSink.wanted` to stop early; `close()` never set it, so such a task ran to its end, past the five seconds the close waits.
- `HttpActionRunner.run(action, progress)` asked for no task when the sink was `ProgressSink.none()`, by identity. A sink made from it (`none().from { … }`) was another object: the runner asked for a task, and followed it, for reports nobody took.
- A look at a task refused for now waited its `Retry-After` up to a minute; the server's own waits are seconds.
- `ThreadScheduledExecutor` cancelled a task without taking it out of its `ScheduledThreadPoolExecutor`'s queue: the task, and what it holds, stayed until its time came.
- `TestHost` ran a call off the turn that was not held in a coroutine of its own. A failure there went to the coroutine's handler, and the test went on as if nothing had failed.

## Decision

- **`ApiTasks.close()` tells every task it is no longer wanted** (`wanted = false`) before it cancels them: one that cannot be cancelled stops at its next check, and the close waits for it as before.
- **A task past its time answers `404`, swept or not.** Its answer was kept for `kept`; once that is past it counts in no one's limit and is asked for as one no longer kept, without waiting for the sweep (`ActionTasksTest.anAnswerPastItsTime_isNotFound_beforeTheSweepDropsIt`).
- **A sink says whether anything takes its reports: `ProgressSink.listens`.** It is `true` by default, `false` for `none()`, and a sink made with `from` listens when the one it reports to does. The runner asks for a task only when the sink listens.
- **A refused look takes its `Retry-After` for 30 seconds at most** (`HttpActionRunner.LONGEST_RETRY`), and waits that or the runner's `pollInterval`, whichever is longer.
- **A cancelled task leaves the queue at once:** `ThreadScheduledExecutor` sets `removeOnCancelPolicy` on a `ScheduledThreadPoolExecutor`, `ofVirtualThreads`' included.
- **A call off the turn that fails fails the test.** `TestHost.startOffTurn` throws the failure of a call that fails before it first suspends. One that fails later is thrown by the next call to the host's calls (`startOffTurn`, `runHeld`, `runHeldOffTurn`, `runAllHeld`); with no such call after it, it is not seen.

## Consequences

- `ProgressSink.listens` and `HttpActionRunner.LONGEST_RETRY` are new public members, in 0.6.0.
- The tests: `ActionTasksTest.closed_aTaskThatCannotBeCancelled_isToldItIsNoLongerWanted`, `ProgressSinkTest` (`none` and a sink made from it do not listen), `ThreadScheduledExecutorTest.aCancelledTask_leavesTheQueueAtOnce` and `TestHostTest.aCallOffTheTurnThatFails_failsTheTest_atOnceOrAtTheNextCall`.
