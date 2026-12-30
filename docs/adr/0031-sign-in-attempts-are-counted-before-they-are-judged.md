# 0031. A sign-in attempt is counted before it is judged, and a session is made only with what the user is

- **Date:** 2026-12-01
- **Status:** Accepted; the renewal amended by [0093](0093-a-renewal-keeps-the-session.md) (amends [0018](0018-failed-sign-ins-in-the-database.md)); what its last consequence left for a decision is closed by [0035](0035-a-login-is-one-users-however-it-is-typed.md); the session's login column is 255 since [0095](0095-the-store-takes-the-better-form.md), and the limit of 100 is kept by a challenge and the failed sign-ins; a new session is checked against the whole user in one read since [0160](0160-a-sign-in-fits-in-seven-statements.md)

## Context

[0018](0018-failed-sign-ins-in-the-database.md) put the count of failed sign-ins of a user in the database. The service checked the wait, judged the proof, and then counted the failure: attempts sent together all passed the check before any was counted, so a burst tried as many passwords as it had attempts.

The same review found that what a refusal told, and what a session carried, could be wrong:

- the made-up salt of an unknown user came from the name trimmed and in lower case, while the user was looked up by the name as given: a space added changed the salt of a user that exists and not of one that does not;
- a session was made with the roles read before it was made, and making its key takes a while: a change of the user's roles in between ended the sessions it found, and not the one being made;
- a renewal spent the old refresh token and then stored the new session: a failure in between signed the user out;
- a sign-out let go of the session in memory and then deleted its row: a call that read the row in between put the session back, to be answered from memory until its token expired;
- the client derived its key with whatever iteration count the challenge named.

## Decision

- **An attempt is counted in the same step that checks the wait** (`LoginThrottle.attempt`): the count is changed only on the count and time it read, and an attempt that lost that race reads again. A success clears the count; a failure has nothing left to do.
- **The made-up salt comes from the name exactly as the user is looked up by.**
- **A session just stored is checked against the user as stored now**; if the login or roles differ, or the user is gone, it is ended and the sign-in or renewal refused. A change of roles or login through the API (an update that names either) ends the user's sessions before it is written and again, by the user, after it commits.
- **A renewal stores the new session first and spends the old token after**; the notice to other instances failing does not fail the renewal.
- **A sign-out lets go of the session before and after deleting its row.**
- **An access token past its time answers for nothing but does not end the session.**
- **The client answers a challenge only with an iteration count from 4096 to 1,000,000 and a salt of at least 16 bytes.**
- A login longer than 100 characters is refused where it would be written: a session and a challenge keep that much of it.

## Consequences

- A burst of attempts on one account is held to the same count as attempts one after the other, on any number of instances.
- A sign-in that races a change of the user's roles is refused, as wrong credentials are; a renewal that races one ends the session. Either way the user signs in again.
- Two things are left as they were, for a decision: a login is not unique, nor compared without regard to case; and changing a password does not end the user's sessions.
