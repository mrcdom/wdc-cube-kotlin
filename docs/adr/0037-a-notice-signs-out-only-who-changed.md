# 0037. A notice that a user's sessions ended signs out only a user who changed

- **Date:** 2026-12-02
- **Status:** Accepted (amends [0036](0036-a-remote-view-follows-its-user.md)); amended by [0046](0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md): a page no longer keeps the stamp (it stays only on the server, with each persistent sign-in); a notice asks the page's own session, which a page signed in after the change has anew

## Context

[0036](0036-a-remote-view-follows-its-user.md) signs a remote view out when a notice says its user's sessions were ended. The notice names a user, not a moment: it may arrive late — a link between instances that was down delivers what it kept, and on PostgreSQL without the mesh an instance hears its own notice come back. A page signed in *after* the change, with the new password, was then signed out. 0036 listed that as a consequence, and with it another: what a page kept of its user was read just after the sign-in, not taken from the row the proof was checked against.

The first of the two made a test fail on PostgreSQL — the notice of one test's change arriving during the next —, which is the same thing a user would see.

## Decision

- **The sign-in gives what the user was when it was proved**: `AuthResult.userStamp`, made by `AuthenticationServiceImpl.login` from the very row the proof was checked against (login, roles and the password's verifier, as one digest). It stays inside the server: the API's answer does not carry it. `CredentialsCheck` hands it to the remote application with the user (`Subject.stamp`), and that is what the page keeps.
- **A notice signs a remote view out only when its user is no longer that** (`RemoteRootPresenter.signOutUser`): the same check a page makes after missed notices. A user who cannot be read — deleted — is signed out.

## Consequences

- A notice that arrives late, or twice, signs out no one who signed in after the change.
- Nothing is left between what a sign-in proved and what the page compares with later.
- A notice for a user who is still what they signed in as does nothing: ending a user's sessions without changing the user (nothing in the Store does) no longer signs their remote views out.
- As after missed notices, roles or a login changed and changed back between the sign-in and the notice pass.
