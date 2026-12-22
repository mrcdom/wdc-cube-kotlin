# 0057. A released application ends its session

- **Date:** 2026-12-21
- **Status:** Accepted; amended by [0059](0059-a-sign-in-after-the-release-ends-its-persistent-sign-in.md) (a sign-in that ends after the release ends its persistent sign-in too). Amends [0046](0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md) and [0056](0056-what-the-application-keeps-on-the-client.md) (who signs out a released application); follows the Java framework, whose `StoreApplication.release` ends the API session of a released application

## Context

Every app holds a session of the API ([0046](0046-the-sign-in-is-an-action-and-every-app-holds-an-api-session.md)): one row in `EN_USER_SESSION`, good for seven days unless a sign-out ends it. Only the remote view ended it when its application went away: `RemoteRootPresenter.release()` signed out the session's own sign-in, and kept the persistent token in the browser ([0056](0056-what-the-application-keeps-on-the-client.md)).

No other host released its application. The desktop app closed its window with `exitApplication`. The native Android view's `MainActivity.onDestroy` released the root view, not the application; Compose Android released nothing, though each rotation makes it a new activity and a new application. iOS and the two web apps released nothing either. The session of an app that was closed stayed good on the server until it expired, though nothing could use it any more: its tokens live only in the app's memory.

The Java framework ends the session in `StoreApplication.release`, which a closed Vaadin page and a remote session let go of reach.

## Decision

**`RootPresenter.release()` ends the session, once.** When a session is open (`StoreSession.isOpen`), it starts the sign-out of its own sign-in on the server (`session.signOut()`, with no persistent token), then releases the presenters at once. The persistent token stays in the client's storage, and the server keeps it good: the next run opens a new session with it. The sign-out runs off the application's actions, which end with it, in a scope of its own (`releaseSignOutScope()`: `Dispatchers.Default` by default; the remote view gives one on `Dispatchers.IO`, since its actions run in the server, on blocking calls to the database). `releaseSignOut` is its job, `null` when the application was released with no session. A second `release()` signs nothing out again.

**What a released application still does touches neither the persistent sign-in nor what the client keeps.** A release does not stop an action under way: a sign-in on its way can end after it. Its session is signed out as it opens (`startSession`). An undone sign-in only signs out its session (`undoSignIn`). A session found lost or expired is left as it is (`sessionLost`; *corrected in 2026-12: this also named `expireSession`, which had no caller and was removed by [0068](0068-the-store-uses-the-names-of-the-java-store.md)*), instead of revoking the persistent sign-in and removing the token from the client.

**`RemoteRootPresenter.release()` no longer signs out by itself.** It stops the page's loads and releases its remote part, then, even if that failed, `RootPresenter.release()` (in a `finally`).

**The desktop and the two Android apps release their application.**

- **Desktop:** a shutdown hook releases the application and waits up to 2 s for `releaseSignOut`, however the process ends (the window closed, Cmd+Q, a signal). A server that does not answer in that time leaves the session to expire.
- **Native Android view:** `MainActivity.onDestroy` releases the application along with its root view. Each `onCreate` makes an application of its own, so the application lives exactly as long as its activity. A rotation does not destroy it: the manifest takes the orientation and size changes itself. A change it does not take (the language, the dark theme) makes a new activity and a new application, which opens a session with the persistent token; releasing the old one ends a session nothing else could use.
- **Compose Android:** `MainActivity.onDestroy` releases the application. Its manifest leaves every configuration change to Android, so a rotation, too, makes a new activity and a new application, which resumes with the persistent token.

**iOS (native and Compose) and the web apps do not release.** Killing an iOS app gives no time for a request to leave. A web page could sign out on `pagehide`, but it fires on a reload too, which is a new application that resumes with the persistent token, and the browser does not promise that the request leaves. Their sessions expire on the server, as before.

## Consequences

- A closed desktop app, or an ended Android activity, no longer leaves a session good for seven days on the server. The persistent sign-in is unchanged: "keep me signed in" still works on the next run.
- The desktop process can take up to 2 s more to end when the server is slow or out of reach. The window is gone by then.
- Android ends a session on every configuration change its activity does not take itself (on Compose Android, a rotation too), and the new activity opens another with the persistent token. The Store's sign-in is always persistent, so the user stays signed in.
- The desktop and Android apps release their application on their own thread (the shutdown hook's, the main one), not the presenters': a navigation under way runs alongside the release, as the remote view's already did. A presenter it makes after the release is not released.
- The tests that release an application with a user signed in now leave a sign-out running after them; it only deletes the session row of a refresh token the next test does not use.
- Tests (`PersistentSignInTest`): a released application ends its session, keeps its persistent token on both sides, and the next run signs in with it; one released with no session signs nothing out; a sign-in that ends after the release is signed out, and the persistent sign-in stays.

## Alternatives considered

- **Release only when the Android activity finishes (`isFinishing`).** An activity destroyed for a configuration change would leave its application, and its session, behind: the next activity makes a new one anyway.
- **Stop the application's actions at the release** (cancel `presenterScope`). A sign-in cancelled after the server took it would leave its session open all the same, and the login's undo path would run; signing out the session as it opens covers that case.
- **Sign out the persistent token too.** It would undo "keep me signed in" whenever an app closes ([0056](0056-what-the-application-keeps-on-the-client.md) rejected it for the remote view on the same grounds).
