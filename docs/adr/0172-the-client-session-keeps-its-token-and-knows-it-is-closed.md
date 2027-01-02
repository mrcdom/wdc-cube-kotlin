# 0172. The client session keeps its token and knows it is closed

- **Date:** 2026-12-30
- **Status:** Accepted. Amends [0164](0164-every-action-of-a-session-application-sees-the-session-lost.md).

## Context

The review of [0169](0169-small-forms-settled-by-the-review-of-the-deviations.md) weighed the client's session (`UserSession`, `SessionApplication`). Five forms did not pass:

- A wrong sign-in answered `null`, while every other refusal of an action is an `ApiException` with a code. The blank name was refused by the framework.
- The application kept the persistent token and handed it back to `signOut(token)`, so the session did not know its own sign-in.
- The application kept a flag for "released", and the session did not know it was closed.
- A renewal told the application nothing of the user it answered: a changed name stayed old.
- `endSession` waited for the server's sign-out before it cleared the screen, so an unreachable server held the page.

## Decision

- **A wrong sign-in is the refusal `session.INVALID_CREDENTIALS`.** The login refuses a blank name before it asks the server, and clears the subject then. When the sign-in fails with an `Exception` (not an `Error`, nor a cancellation), it clears the subject too, and stays silent when the session is closed (`LoginPresenter.onEnter`).
- **The session keeps the persistent token it started with.** `signOut()` ends it; a renewal keeps it; a renewal the server refuses forgets the access and refresh tokens but keeps it, so a lost session still ends its persistent sign-in.
- **The session knows it is closed** (`isClosed`). `close()` marks it, forgets it at once and gives back the sign-out of its session, which the application runs off the turn. A sign-in that finishes on a closed session signs out its session and the persistent sign-in it made, then fails; a resume signs out only the session. `SessionApplication` reads `session.isClosed` and keeps no flag of its own.
- **A renewal hands over the user it answered** (`onRenewed(user)`), and the application replaces its user, name and roles alike, when the id is the same.
- **`endSession` clears the screen first:** the user is forgotten, `sessionEnded` runs, then the server is told, in a `finally`, so a failing hook still signs out.
- **`startSession(user, persistentToken)`**, and `endedTheSession(caught)` recognises a refusal of an expired session whose session is already lost.

## Consequences

- A release that comes between a sign-in that succeeded and `startSession`, or during `sessionStarted`, still ends the persistent sign-in the new sign-in made: `startSession` checks `isClosed` before and after the hook and, when closed, keeps nothing and signs that persistent sign-in out. A closed session no longer signs out, so this is the application's to do.
- `ClientSessionStateTest`, `SessionApplicationTest` and `PersistentSignInTest` cover a closed session, the order of a sign-out and the user a renewal hands over.
