# 0104. A session's life is the registry's, and the host fixtures run over the socket

- **Date:** 2026-12-23
- **Status:** Accepted

## Context

A review of the remote view found a few places where the host and its bridges did less than they should:

- How long a session of a signed-in user waits for its page once the socket closed was fixed at 3 minutes. A host could neither shorten it nor keep no session past its socket, as one that must free its memory at once.
- The host fixtures ran only in process, against the `RemoteDispatcher` on a connection the test holds. Nothing ran them through the WebSocket route that serves them, with its close codes.
- The TypeScript bridge's patch marker was a static field of `ViewBinding`, not a constant of the package.
- A failure to send the hello, the socket having closed meanwhile, was left as an unhandled rejection.
- The React package had no tests of its own.

## Decision

- **The registry says how long its sessions live.** `RemoteApplicationRegistry.sessionLifeSpan`, 3 minutes unless set (`RemoteApplicationSupport.DEFAULT_LIFE_SPAN`), is given to each session the registry makes, its first life included, in place of a parameter of `RemoteApplicationSupport`. It applies to the sessions whose application outlives its connection (`keepsSessionWithoutConnection`).
- **Zero keeps no session past its socket** (`isImmediateRelease`): each waits only `GRACE_AFTER_DROP` (30 seconds) for its client once its socket closed, as one of a page with no user. A negative life span is refused.
- **The Store reads it from `server.sessionTtlSeconds`**: none or a negative number for the default, `0` for none past the socket, a number of seconds otherwise.
- **The host fixtures also run over the WebSocket route** (`HostConformanceOverWebSocketTest`, in `remote.backend`'s tests, with `remote.backend.javalin` a dependency of those tests only): a real server and a real socket, the close codes the socket gets, and a step after the host closed the socket on a new one.
- **`PATCH` is a constant the package exports**, and a whole scope that replaces a view's drops the marker.
- **A hello that cannot be sent closes the socket**, and the next connection tries again; only a key pair that cannot be made stops the page (the two failures are caught apart).
- **The React package has tests** (`npm test`, Vitest in jsdom): a view the host released can't be bound again, and a view released while on screen goes when it leaves it. The CI runs them.

## Consequences

- An application that built its `RemoteApplicationSupport` with a `lifeSpan` sets `sessionLifeSpan` on its registry instead; the change is in the 0.6.0 notes.
- A session keeps the life span of the registry that made it: set it before the host takes sessions. Whether a session outlives its connection is read when its socket closes, so a change to or from zero applies at once to every session; another value applies only to the sessions made after it.
- Every host fixture now also passes through Javalin; a fixture whose close the route answered differently from the dispatcher would show here.
- The tests cover a registry's life span given to its sessions, from the moment each is made, a life span of zero releasing a session its application would keep, and a negative one refused.
