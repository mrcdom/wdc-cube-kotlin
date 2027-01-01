# 0106. Small forms take the clearest shape

- **Date:** 2026-12-24
- **Status:** Accepted; the rule that a user is deleted only by its key is withdrawn by [ADR 0124](0124-a-repository-refuses-only-a-delete-that-names-no-row.md); the clean-up of expired sessions runs on the scheduler its settings give, from when the service is made, by [ADR 0140](0140-the-background-work-gets-its-scheduler.md): `startCleanup` is gone, the times are the same; the CORS options (`CorsOptions`, `allowMethods`, `maxAge`) are gone, and CORS takes a `CorsSettings`, by [ADR 0193](0193-cors-takes-its-settings-and-answers-the-preflight-first.md)

## Context

A review of the framework and the Store found small differences in form: names, messages, defaults and checks. None of them changes the architecture, but each had a clearer shape that was not the one in use. This record keeps the choices made for this pass, so that each can be told apart from a slip.

## Decision

**Core.**

- An event code that a scope does not declare fails with `"<Scope>: event code <n> is not declared"`.
- The default `onActionFailure` of a presenter alerts with `"During an action of <Presenter>"`, so the log names who failed.

**Remote host.**

- Alerts name what failed: `"During the form data of <key>"` and `"During the event <event>"`.
- A released session is logged at `debug`. One line per session at `info` was noise.
- The answer that creates a session is `creationAnswerDue`, and a session starts from an intent with `startFrom`.
- An answer that could not be sent is the host's own `ResponseNotSent`, an `IOException`. `RemoteDispatcher.isDisconnection` tells it apart by its type, not by its message, and looks at its cause: the socket's failure there counts as a disconnection, the application's own does not. Any other `IOException` counts as the socket's, whatever its message.

**OpenAPI.**

- A parameter states `required` only when it is required.
- A parameter leaves out `style` and `explode` when they are the defaults.
- A request body takes the input's description (`OperationDoc.body(…, description)`).
- An operation's failures are joined by a blank line.

**CORS** (`CorsOptions`):

- The preflight answers 204.
- `Access-Control-Allow-Methods` lists the methods the server takes (`allowMethods`, a new option, by default `GET, POST, PUT, PATCH, DELETE, OPTIONS`), not the one the browser asked for. The routes still answer 405 to a method they do not take.
- A preflight (an `OPTIONS` with `Access-Control-Request-Method` or `-Headers`) carries `Access-Control-Max-Age`, 600 seconds unless `maxAge` says otherwise. A negative value leaves it out.
- A wildcard origin (`*.example.org`) is only for `https`, with no port written (`:443` included). Any other wildcard is refused when CORS is installed, and the error says why: on `http`, anyone on the network could answer as a subdomain.

**Store.**

- The clean-up of expired sessions, sign-ins, challenges and failures first runs after 10 minutes, then every hour (`AuthenticationServiceImpl.startCleanup(executor, firstAfterSeconds, intervalSeconds)`; the new parameter comes second). It only keeps the tables small, so once a minute was more work than it bought.
- `signOutIfChanged` signs the user out when the session stands but belongs to another user, not only when it ended.
- A user is deleted only by its key (`userId`). A delete by name or role is refused: it would take whoever matched.
- The Home builds its screen only when it is first applied (`initialization`). The second test, that the products panel was missing, could never be true.

## Consequences

- The alert and log texts changed. A test that compared the old ones was updated.
- The preflight's status is 204, not 200. A client that checked for 200 has to accept 204, as browsers already do.
- A configuration with `http://*.…` or a wildcard with a port no longer starts. It has to list the origins or use `https` without a port. The Store already set `maxAge = 600`, so its preflights do not change.
- `OperationDoc.body` has a new parameter with a default value. Existing source compiles unchanged, but the JVM signature changed: code compiled against an earlier build must be compiled again. `CorsOptions.allowMethods` is new public API. Both are in the ABI dump.
- Tests: `HttpOptionsTest` covers the wildcard rule and the default `Max-Age`. `AbstractUserRepositoryTest` covers the delete by name. `SignInCleanupTest` covers the schedule. `AnswerNotSentTest` covers how a failure of the socket is told from one of the session.
