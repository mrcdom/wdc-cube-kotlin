# 0200. A failure no action can throw fails the test

- **Date:** 2027-01-01
- **Status:** Accepted; amends [0136](0136-the-client-is-one-host-and-the-framework-makes-the-remote-sessions.md), [0165](0165-a-task-learns-it-is-no-longer-wanted-and-a-cancelled-one-leaves-the-queue.md) and [0199](0199-an-answer-that-fails-fails-the-action-it-waited-for.md). The WDC Store's tests that run a `TestHost` are under `runTest` since then, so they are told of such a failure too

## Context

Under a `TestHost`, the failure of a call off the turn that comes after `startOffTurn` returned was kept for the next action's end or the next call to the host's calls. A load that waits for a gate the test opens fails when no action is in progress. A test that ended there, or read the scope and ended, passed.

## Decision

- **A host is told of both ends of a turn: `ClientHost.turnTaken()`**, when an outermost `runAction` gets the turn and when `await` has it again, **and `turnGivenBack()`**, once for each. Both do nothing by default. An action waiting in `await` has no turn.
- **`TestHost` counts the turns.** A failure that comes while an action has the turn, or is giving it back, is thrown by that action, as before. A second one that comes before the action throws the first is left uncaught.
- **With no such action, the failure is left uncaught**, and `runTest` fails the test with it. It is no longer kept for the next action or the next call to the host's calls.

## Consequences

- Under `runTest`, a failure that comes while the test runs, with no action to throw it, fails the test. It is reported when the test ends, so a test that expects it cannot catch it where it happens.
- Outside `runTest`, an uncaught failure goes to the platform's handler, and the test passes. Before, the next action threw it. The WDC Store's tests run under `runBlocking`, so they are on this side; their loads run in the process and rarely suspend.
- Some failures are still not the test's:
  - one that comes after the test ended, since `runTest` does not wait for the host's calls: the next `runTest` of the process reports it;
  - one thrown by an action whose caller only logs it, such as an action the application launches in a scope of its own;
  - one kept for an action that holds the turn and never ends;
  - a report that fails when no action has the turn: it fails the call that reports, as any call that fails at once does its caller, and the load then fails as any other.
- The tests are `TestHostTest.aCallThatFailsWhileAnActionHasTheTurn_failsThatAction` and, on the JVM, `UncaughtFailureTest`, which looks at how another `runTest` ends.

## Alternatives considered

- **Leaving every such failure uncaught.** An action that can throw it says where it came from ([0199](0199-an-answer-that-fails-fails-the-action-it-waited-for.md)).
- **A count kept by the application.** Only a test host needs it.
