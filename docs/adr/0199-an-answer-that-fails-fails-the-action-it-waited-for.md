# 0199. An answer that fails fails the action it waited for

- **Date:** 2027-01-01
- **Status:** Accepted; amends [0136](0136-the-client-is-one-host-and-the-framework-makes-the-remote-sessions.md), [0137](0137-presenters-are-tested-on-a-test-host.md), [0165](0165-a-task-learns-it-is-no-longer-wanted-and-a-cancelled-one-leaves-the-queue.md) and [0198](0198-what-a-presenter-keeps-for-itself-is-its-own-state.md); amended by [0200](0200-a-failure-no-action-can-throw-fails-the-test.md) (a failure no action can throw is left uncaught, and fails the test)

## Context

The answer of a load started by an action waits for its turn. Under a `TestHost` it runs as an action gives the turn back, when `startOffTurn` has already returned. A failure its guard does not catch (an `Error`, such as the `AssertionError` of a screen that cannot be written) had no caller left: the host kept it for the next call to the host's calls. A test whose last step was that action, and that then read the scope, passed.

## Decision

- **A host is told when a turn is given back: `ClientHost.turnGivenBack()`.** `CubeApplication` calls it at the end of an outermost `runAction`, failing or not, and when `await` lends the turn, before the action waits. It runs without the turn, in the coroutine that ran the action. At the end of an action it is past the guard, so what it throws reaches the action's caller; in `await` it is thrown out of the `await`. It does nothing by default, and a remote session's host leaves it so.
- **`TestHost` throws there the failure it kept.** The action that gives the answer its turn fails: the one that started the load, unless another was waiting before the answer. What is thrown is always an `Error` (another failure goes inside an `AssertionError`), which the guard of an action that waits does not catch. When the action itself failed too, the answer's failure is thrown, with the action's suppressed in it, so a test that expects the action's failure does not hide the other.
- **`TestHost` resumes its calls at once, whatever the thread is doing.** Its dispatcher runs each where it is resumed. `Dispatchers.Unconfined` queues a coroutine resumed inside another of its own, and the answer then ran after the action had returned.

## Consequences

- A test needs no further call to the host to see the failure of an answer that waited for a turn.
- A call that really suspends, and fails when no action is in progress, has no action to fail. Its failure is thrown by the next action, or the next call to the host's calls; with neither after it, it is not seen. An example is a call that waits for a gate the test opens. A held call (`hold()`) fails the `runHeld`, `runHeldOffTurn` or `runAllHeld` that runs it.
- The tests are in `TestHostTest`: a screen that cannot be written, an answer that breaks, a report that breaks, two answers, an action that fails too, one that waits, one ahead of the answer, and one resumed on `Dispatchers.Unconfined`.
- An action whose body catches every `Throwable` around its `await` hides the failure.

## Alternatives considered

- **Throwing it in `startAt`, `back` and `history()`.** A test may end reading the scope, and would still pass.
- **Leaving it uncaught, for `runTest` to report.** It depends on the test running under `runTest`, and the failure comes at the end, away from the action that caused it.
