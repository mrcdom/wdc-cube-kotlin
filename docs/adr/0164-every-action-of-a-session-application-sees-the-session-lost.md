# 0164. Every action of a session application sees the session lost

- **Date:** 2026-12-30
- **Status:** Accepted. Amends [0138](0138-sign-in-and-sessions-are-modules-of-the-framework.md) (where the session is lost) and closes three gaps of its sign-in. Amended by [0172](0172-the-client-session-keeps-its-token-and-knows-it-is-closed.md): the session keeps its token and knows it is closed.

## Context

`SessionApplication` (`framework-cube-session`) took the platform's runner as `abstract val actions`, and lost the session in `call(action)`: an action that is not public, still refused with `api.SESSION_EXPIRED` after the runner's one renewal, ran `sessionLost()` in a turn of the actions before the refusal went on. The check was in `call` only. A presenter that ran `app.actions.run(action)`, the form `ActionContract`'s own sample shows, got the refusal and kept a session the server no longer had; the Store's presenters all went through `call`, so the gap was one of convention, not of the Store.

The sign-in of `framework-auth` had three smaller gaps:

- A step after the session was stored could fail: re-reading the user, signing the access token, the persistent sign-in. The failure went to the caller, and the session stayed held and stored, nobody holding its tokens, until it expired.
- `AuthTables` took an empty prefix, which names the constraints and indexes as `EN_` does (`PK_USER_SESSION`, …): two sets of tables in one schema would collide.
- `RemoteHosting`, when the making of a session failed and its release failed too, kept the release's failure only if it was an `Exception`; an `Error` replaced the making's.

## Decision

- **The platform gives the raw runner as `runner`** (`protected abstract val runner: ActionRunner`), over the application's `session`, as `actions` was given before. `UserSession` runs the session's own actions (the sign-in, its renewal, the sign-out) on it.
- **`actions` is the application's, and is final.** It runs each action on `runner`. An action that is not public and is refused with `api.SESSION_EXPIRED` loses the session there (`sessionLost()`, in a turn of the actions), before the refusal reaches its caller. No way of calling it skips the check: `actions.run(action)`, `actions.run(action, progress)` of a delivery, and `call`. Only the platform's own code reaches `runner`, which is protected (the Store's test mock makes it public, for its tests to wrap).
- **`call(action)` and `call(action, progress)` stay as short forms** of `actions.run`.
- **A session whose making fails is ended.** `AccessContextCache.open` removes the session it held and stored when storing it or re-reading the user fails. `AuthenticationServiceImpl.signIn` and `resume` end it when the access token or the persistent sign-in fails. A failure of the removal is kept on the first one (`addSuppressed`), which goes on to the caller. The sign-in is counted once its answer is made.
- **The prefix of the auth tables is letters, digits and `_`, never empty.**
- **`RemoteHosting` keeps any failure of the release** on the making's failure, an `Error` included.

## Consequences

- A platform's application overrides `runner` in place of `actions`. In the Store: the Compose and native applications, `RemoteStoreApplication` and the test mock, whose `runner` is public so a test can wrap it (`val real = app.runner`).
- A test that wraps the runner wraps `runner`, not `actions`: wrapping `actions` in `runner` would run the guard inside itself.
- `framework-cube-session` and `framework-auth` are new in 0.6.0, so nothing published changes.
- The tests: `SignInCleanupTest.aSessionWhoseMakingFails_isNotLeftOpen` (a users' source that fails on the re-read leaves no session stored), `AuthTablesTest` (an empty prefix is refused), and `SessionApplicationTest` over `runner`, whose `anActionRefusedForTheSession_losesIt_whateverTheWayItIsCalled` runs the action straight through `actions.run`.
