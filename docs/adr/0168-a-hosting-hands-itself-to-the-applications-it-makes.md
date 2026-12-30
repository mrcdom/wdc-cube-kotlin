# 0168. A hosting hands itself to the applications it makes

- **Date:** 2026-12-30
- **Status:** Accepted. Amends [0136](0136-the-client-is-one-host-and-the-framework-makes-the-remote-sessions.md).

## Context

[0136](0136-the-client-is-one-host-and-the-framework-makes-the-remote-sessions.md) gave `RemoteHosting<A>(security, make)` the making of each remote session: `make(id)` made the application, and its constructor called `hosting.attach(this, id, content)`. Two things did not fit:

- **The factory could not reach its hosting.** An application attaches itself to the hosting that makes it, but `make(id)` got only the id. The Store wrote `lateinit var hosting; hosting = RemoteHosting(security) { id -> RemoteStoreApplication(id, hosting) }`, and the framework's own samples showed that form: a forward reference to the object being built.
- **The release went through the hosting.** `hosting.release(app) { super.release() }` let go of the session once, released the application and took the session out of the registry. The session's support already knew its registry and released once on its own (`release(): Boolean`), so an application kept its hosting only to release itself through it.

## Decision

- **The factory gets the hosting and the id.** `RemoteHosting<A>(security, make: (hosting: RemoteHosting<A>, id: String) -> A)`, and the hosting calls `make(this, id)`. An application that does not need the hosting writes `{ _, id -> App(id) }`; Kotlin does not adapt a one-argument constructor reference to a two-argument factory.
- **The support releases.** `RemoteApplicationSupport.release(releaseApp: () -> Unit)`:
  1. it lets go of the session once (its calls off the turn, the files asked for, the browser's view and the browser). A failure there is logged and still counts as the first release, so the application is released anyway;
  2. it runs `releaseApp`, which releases the application itself; a failure is logged;
  3. finally it takes the session out of the registry, since releasing the application's calls may have marked it for a flush again.
  
  A second call does nothing. An application releases with `override fun release() = remote.release { super.release() }`.
- **`RemoteHosting.release(app, releaseApp)` is removed**, and the support's `release(): Boolean` is no longer public.
- **Nothing of a hosting is static.** The server makes its hosting and hands it to what serves the sessions. In the Store, `BusinessContext` builds it from `RemoteStoreApplication.hosting(security)` and gives it to `RemoteUserSessions`; the application keeps it only to attach.

## Consequences

- The Store's remote application and the framework's samples lose the `lateinit` forward reference. The hosting is a constructor argument the application uses once.
- A remote application written for 0.5.0 changes its factory (`{ hosting, id -> … }` or `{ _, id -> … }`) and its release (`remote.release { super.release() }`).
- The order of the release is the one `RemoteHosting.release` had; only its owner changed.
