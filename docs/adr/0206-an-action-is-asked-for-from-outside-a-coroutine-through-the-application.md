# 0206. An action is asked for from outside a coroutine through the application

- **Date:** 2027-01-02
- **Status:** Accepted; amends [0136](0136-the-client-is-one-host-and-the-framework-makes-the-remote-sessions.md) and [0138](0138-sign-in-and-sessions-are-modules-of-the-framework.md).

## Context

What an application does comes, most of the time, from an event of its views, whose body already runs as an action. Some of it does not: the first navigation, an address the browser changed, a timer, a notice from another server that a user's sessions were ended. There, nothing is suspending, and `CubeApplication.runAction` and `flip` are.

The Store had the answer, `launchAction` and `launchNavigation`, in its own application class. The framework had none, though its documentation named them: the README of `framework-cube-session` and `RemoteHosting.forEachApplication`. A second application would have had to write them again.

The hooks of a session had the same gap. `sessionEnded` runs in the turn of the action that found the session lost, but it was not `suspend`, so it could not navigate to the login: it had to launch a navigation, to run after that action.

## Decision

- **`CubeApplication.launchAction(work)` runs `work` as an action of the application, from anywhere,** and answers its `Job`. It waits for its turn (`runAction`). What it fails with, an `Error` too, goes to `alertUnexpectedError`; a cancellation only ends it. Once the application's release begins, nothing starts, not even what was waiting for its turn. `launchNavigation` is the same function, by the name of its most common use.
- **Where it runs is `CubeApplication.launchScope`.** By default it is the host's (`ClientHost.launchScope`), or else the application's own scope, which the release cancels. A remote session answers the scope its deliveries run in, for its actions block on the database, and that scope is cancelled with the session. The Store answers its `presenterScope`, as before, in a remote session too: there, its launched actions run on that one thread, and the release stops the ones that wait, not the one running.
- **`SessionApplication.sessionEnded` and `userRenewed` are `suspend`.** They run in the turn of what ended or renewed the session. A lost session may go to the login right there: `if (how == SessionEnd.LOST) LoginKeys(this).flip()`. What fails in that hook, a timeout of its own included, is told to `alertUnexpectedError`, and the caller of the refused action is still answered the refusal. The same holds for a renewal: the call that asked for it waits for `userRenewed`, then goes on with the new session, even when the hook fails. A navigation there is better launched, to run after that call.

## Consequences

- An override of either hook adds `suspend`.
- `sessionEnded(UNDONE)` may come once the application is released, for a sign-in that opened too late: a hook navigates only for the ends it knows.
- The Store still launches its way to the login, after the action that found the session lost.
- `LaunchActionTest` shows the turn, the failures and the release; `SessionApplicationTest` shows a lost session going to the login from the hook, and each hook that fails.

## Alternatives considered

- **Only the launch, with the hooks as they were:** the login would always come after the action, and an application could not choose.
- **Running `launchAction` where a delivery's call runs (`startOffTurn`):** a test host that holds the loads would hold the actions too.
