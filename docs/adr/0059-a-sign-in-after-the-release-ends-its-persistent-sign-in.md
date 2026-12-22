# 0059. A sign-in that ends after the release ends its persistent sign-in

- **Date:** 2026-12-22
- **Status:** Accepted. Amends [0057](0057-a-released-application-ends-its-session.md) (what a sign-in that ends after the release leaves); follows the Java framework, whose `StoreSession` ends the persistent sign-in of a sign-in that ends after `close()`

## Context

A release does not stop an action under way: a sign-in on its way when the window closed, or the tab, can end after `RootPresenter.release()`. [0057](0057-a-released-application-ends-its-session.md) signed out the session such a sign-in opened, and kept the persistent token it made, in the client's storage and on the server.

Nothing is left to use that token. In the remote view, the host can no longer send it to the browser, so it stayed good on the server, held by no one, for 30 days. On the desktop and Android it was still written to the device, but only for a sign-in that ended while the app was closing.

## Decision

**A session that opens after the release ends at once, with the persistent sign-in a new sign-in made.** `RootPresenter.startSession` keeps nothing on a released application: no subject, no token in the client's storage. It starts `signOutLate`, which signs out the session and the persistent token of that sign-in (`session.signOut(signedIn.persistentToken)`), on the release's own scope, and keeps the job in `releaseSignOut`. No host waits for it: the desktop reads `releaseSignOut` once, right after the release, and the others do not wait at all.

**A release that comes while the sign-in is kept counts too.** `release()` runs on the host's thread (the desktop's shutdown hook, Android's main thread, the remote registry's), and `startSession` on the presenters'. `released` is `@Volatile`, and `startSession` reads it again after keeping the subject and the token: a release that came in between takes them back and starts `signOutLate`. A release that comes after that second read is an ordinary release ([0057](0057-a-released-application-ends-its-session.md)): the session ends, and the persistent sign-in stays, already kept.

**A resume keeps the client's token.** A resume makes no persistent token (`signedIn.persistentToken` is `null`), so only its session ends, and the token it resumed with stays good on both sides, for the next run.

**A server that cannot prove it holds the credentials ends the persistent sign-in too.** `StoreSession.signIn` already signed out the session of such a sign-in; it now passes its persistent token as well (`quietlySignOut(refreshToken, persistentToken)`), since the client throws both away. The Java framework does the same.

**The released application no longer opens the Home.** With no subject kept, the login's way to the Home stops at the guards and stays on the login: nothing reports a failed Home for a sign-in the release ended.

## Consequences

- A sign-in that ends after the release, or whose server was not authentic, leaves no persistent sign-in good on the server.
- On the desktop, the late sign-out may not leave before the process ends: a sign-in that ends during the shutdown can leave its persistent token good on the server, held by no one, until it expires. Before, it was at least kept on the device.
- A remote view whose socket is already gone when a sign-in ends still keeps its token in a storage that no longer reaches the browser: the release that follows is an ordinary one and keeps the persistent sign-in ([0057](0057-a-released-application-ends-its-session.md)). That one also stays good, held by no one, until it expires.
- In all hosts the same rule applies. On the desktop and Android, a sign-in that ends while the app is closing leaves no "keep me signed in": the next run asks for the sign-in. That only happens when the app closes in the middle of a sign-in.
- Tests (`PersistentSignInTest`): a sign-in that ends after the release ends its session and its persistent sign-in, and the client keeps no token, and the login reports no failure; a resume that ends after the release ends its session, and the token it resumed with stays good. Neither the release that comes between the two reads of `released` nor an unauthentic server has a test: the first needs a release on another thread at that instant, the second a server that answers a wrong signature.

## Rejected

- **Revoke only in the remote view**, where the token cannot reach the client. The desktop and Android would keep a token made by a sign-in the user left on its way; the same rule everywhere, as in Java, is simpler.
- **Keep it, as in 0057.** A token held by no one would stay good on the server for 30 days.
