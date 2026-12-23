# 0093. A renewal keeps the session

- **Date:** 2026-12-23
- **Status:** Accepted

## Context

A renewal (`SessionRenew`, `POST /api/auth/refresh`) took a refresh token and gave a new access token. The Store made a new session for it: a new session id and refresh token, stored first, and then the old session's row deleted on the condition that it still had the old token (ADR 0031). It took two writes, and the access token of the old session stopped working at once. A call already on its way with that token failed and had to renew too.

Java keeps the session: the same id, with a new refresh token and expiry, stored by one `UPDATE` on the condition that the row still has the old token. The calls under way go on. The comparison of the two frameworks of 2026-12-23 found the difference, and the project owner decided for Java's form, in both frameworks.

## Decision

**A renewal is one `UPDATE` of the session it renews.** `SessionStore.renew(renewed, oldRefreshToken)` writes the new refresh token, the new expiry, and the user's login and roles as stored now, where the row has the session's id and the old refresh token. One row changed: this renewal won. None: the token was spent already, here or on another instance, and the renewal gets nothing, as before.

- **The session id stays.** The access token the renewal gives names the same session, and the one it replaces stays good until it expires (30 minutes at most), as any JWT does. A call under way with it goes on.
- **A failure to store it stores nothing.** The `UPDATE` happens or does not, so a database that fails while a renewal is stored leaves the session as it was, to be renewed again. ADR 0031 got the same with a new session stored before the old token was spent. A failure after it (reading the user again for the answer) leaves the client without the new refresh token, and it signs in again, as before.
- **The other instances read the session again.** A copy held elsewhere has the old refresh token, login and roles: the renewal tells them (`SessionEvents.sessionChanged`, the same notice as an end, which drops the copy), and their next use reads the stored session.
- **The login and roles go into the row**, not only into the copy held here. An instance that reads the session after a renewal gets the user as the renewal read them.

## Consequences

- A renewal is one write instead of two, and the calls under way when it happens are not refused.
- A stolen access token is not cut short by a renewal: it lasts until it expires. The window was already the access token's life for a thief who never renews. Signing out, a change of the user's password, roles or login, and the user's deletion still end the session at once.
- A copy held on another instance whose notice was missed keeps the old expiry: past it, that instance answers the new access token as expired until the client renews again, one more round trip. A new session id used to miss its memory and read the database. The notices missed are already handled by dropping every copy when the listening connection comes back.
- A renewal in the same second as the access token it replaces gives the same token: its claims (session, user, issue and expiry to the second) are the same. Nothing tells a token apart by its text.
- For Java: its `renew` writes only the refresh token and the expiry. An instance that reads the session from the database after a renewal gets the roles the user signed in with, not the ones the renewal read. The row should take the login and roles too.

## Status notes

- ADR 0031: a renewal no longer makes a new session. Its failure in the middle leaves the session as it was, by one `UPDATE`, not by storing the new session first.
