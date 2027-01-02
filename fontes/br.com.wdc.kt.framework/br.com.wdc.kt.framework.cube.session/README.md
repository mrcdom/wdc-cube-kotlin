# cube.session

An application with a signed-in user: the cycle of its session, on top of the cube ([ADR 0138](../../../docs/adr/0138-sign-in-and-sessions-are-modules-of-the-framework.md)). Multiplatform, with the targets of `framework-cube`.

```kotlin
dependencies {
    implementation("io.github.mrcdom.wdc.kt:framework-cube-session:0.6.0")
}
```

## The application

```kotlin
abstract class LibraryApplication : SessionApplication(PLACES, tokenKey = "auth.token") {

    override suspend fun sessionStarted(user: SessionUser) {
        // what the application keeps of its user beyond id, name and roles, read with an action of its own
    }

    override suspend fun sessionEnded(how: SessionEnd) {
        if (how == SessionEnd.LOST) LoginKeys(this).flip()
    }
}
```

Each platform gives the runner of the actions (`runner`), over the application's `session` (`UserSession`, of `framework-api`). The presenters run theirs through `actions`, which runs on it: an action that needs a session and is refused for it loses the session there, before the refusal reaches the presenter, whatever the way it was called.

- `startSession(user, persistentToken)`, after a sign-in (`signedIn.user`, `signedIn.persistentToken`): keeps the user (`user`) and the persistent token, in the client's secure persistent storage under `tokenKey`.
- `resumeSession()`: once per run, signs in again with that token.
- `undoSignIn()`: a sign-in whose first screen could not open.
- `endSession()`: the user signs out. The user is forgotten and `sessionEnded` runs first, then the session signs out on the server (`UserSession.signOut`, which ends the persistent sign-in it started with): the screen never waits for the server.
- `sessionLost()`: the server stopped taking the session.
- `call(action)`: `actions.run(action)`, shorter.
- `call(action, progress)`: the same for an action that reports how far it got, its reports handed to `progress` ([ADR 0146](../../../docs/adr/0146-a-long-action-reports-how-far-it-got-to-its-caller.md)).

The hooks are `sessionStarted(user)`, `sessionEnded(how)` and `userRenewed(user)`; a renewal hands the user it answered to the application, which takes it as its `user`, name and roles alike, before `userRenewed`. `sessionEnded` and `userRenewed` run in the middle of someone else's action: one that fails is told to `alertUnexpectedError`, and that action is still answered. `endedTheSession(caught)` tells `alertUnexpectedError` whether a failure is the refusal of a session already lost. Once the application is released, its session is closed (`UserSession.close`): it ends on the server, and the token the client keeps stays, for the next run; a sign-in that finishes after the release is ended at once, with the persistent sign-in it made.

The tests: `SessionApplicationTest`, on a `TestHost` of `framework-cube-test`.
