# 0036. A remote view follows its user

- **Date:** 2026-12-02
- **Status:** Accepted (amends [0035](0035-a-login-is-one-users-however-it-is-typed.md)); amended by [0044](0044-the-store-calls-actions.md): security is always on, so there is always a session to follow; amended by [0046](0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md): the remote sign-in keeps its API session, and the page asks that session (`SessionQuery`) instead of comparing a digest; amended by [0047](0047-the-repositories-are-not-served-over-http.md): the user repository ends the sessions on a change of the user, not the REST API; amended by [0185](0185-the-backend-starts-in-the-reference-shape.md): the backend points the authentication service at `RemoteHostBootstrap.signOutUser` and `signOutChangedUsers`

## Context

A change of a user's roles or login ([0031](0031-sign-in-attempts-are-counted-before-they-are-judged.md)) or password ([0035](0035-a-login-is-one-users-however-it-is-typed.md)) through the API, and the user's deletion (`UserApiController`), end the user's sessions on every instance: a token of the API stops being answered.

A remote view has no such token. Its presenters run on the server, with the user kept in the remote application's memory and the repositories of the server's own process: nothing the server could refuse. A page signed in before the change stayed signed in for as long as it was kept open — [0035](0035-a-login-is-one-users-however-it-is-typed.md) listed it as left to do. And each remote sign-in, which proves the password through the authentication service, left behind a session of the API that nothing used, for its whole refresh window.

## Decision

**When a user's sessions are ended, every remote view signed in as that user is signed out, on every instance.**

- **A notice per user, not per session** — the remote application holds no session to be told about: `SessionEvents.userSessionsEnded(userId)`, in its three forms (one instance alone; PostgreSQL, on the channel `wdc_store_user_sessions_ended`; the mesh, as `user-sessions-ended`).
- **`AuthenticationServiceImpl.endSessionsOf` gives it after the change commits**, to this instance's listeners (`onUserSessionsEnded`) first and then to the other instances — also when a pass over the user's sessions in between fails. (With no transaction around the call — not the backend's case — it goes at once, which is before the write. On PostgreSQL without the mesh an instance also hears its own notice, and asks its applications a second time.) Before the commit the user could still sign in to a remote view with the old password, and a change rolled back should sign no one out.
- **The remote host** (`RemoteUserSessions`, set up in the backend's `BusinessContext`) asks every live remote application (`RemoteApplicationRegistry.applications()`) to sign that user out (`RemoteRootPresenter.signOutUser`). It runs as an action of the application, which checks inside who its user then is — so one in the middle of a sign-in is not missed — and asks the server whether the session still stands (`signOutIfChanged`, a `SessionQuery`): one the server ended is a lost session, as for a client app (`RootPresenter.sessionLost`): the user is forgotten and the login shown, with the notice that the session expired. *(Corrected in 2026-12: this said `expireSession`, which no longer exists.)* The browser gets it at the registry's next flush, or when it reconnects within the session's life (3 minutes without a socket); later it gets a new session, at the login.
- **After missed notices** (each time another instance connects to this one over the mesh; when the PostgreSQL listener's connection is opened again, or took more than one try to open), each signed-in remote application checks its user against the database: what it kept at sign-in — a digest of the login, the roles and the password's verifier (`AuthenticationServiceImpl.userStamp`) — against the same digest now. It is signed out when they differ, when the user is gone, or when the read fails.
- **A remote sign-in keeps no session of the API**: `AuthenticationService.holdsSession` is `false` on the server, and `CredentialsCheck` ends the session as soon as it proved the password. A client's sign-in keeps its own, as before.

## Consequences

- A change of a user's password, roles or login through the API, or the user's deletion, reaches the user's remote views wherever they run — with the mesh or PostgreSQL between the instances. On H2 without the mesh, on the instance that made the change.
- The check after missed notices costs one read for each signed-in remote view, each time a connection between instances comes back. Signing everyone out instead would sign every remote user out on every restart of any instance.
- That check lets through roles or a login changed and changed back while the notices were down; a password written is always noticed (each write has a new salt). A change made straight in the database reaches a remote view only at such a check.
- A remote sign-in still makes the key pair of a session it then ends.
- A notice goes by the user, and may arrive late (a link that was down delivers what it kept): a page signed in after the change, with the new password, is then signed out once, and signs in again.
- What a page keeps at sign-in is read just after the sign-in, not taken from the row the proof was checked against: a change that commits between the two, and whose notice is then lost, is not seen by the check after missed notices.
- On PostgreSQL without the mesh, an instance that dies between committing the change and giving the notice leaves the other instances untold; with the mesh, its return makes them check.
