# cube.test

Test support for presenters, with no view and no server ([ADR 0137](../../../docs/adr/0137-presenters-are-tested-on-a-test-host.md)). Multiplatform, with the targets of `framework-cube`. For an application's test scope:

```kotlin
dependencies {
    testImplementation("io.github.mrcdom.wdc.kt:framework-cube-test:0.6.0")
}
```

## The test application

The application under test installs a `TestHost` as its client:

```kotlin
class LibraryTestApplication(actions: ActionRunner) : LibraryApplication(actions) {

    val host = TestHost(this)

    private val views = TestViews<ViewMock>()
        .register(LoginScope::class) { LoginViewMock(it) }
        .register(ShellScope::class) { ShellViewMock(it) }

    init {
        useHost(host)
    }

    fun viewOf(scope: Scope): ViewMock? = views.viewOf(scope)
}
```

A page reloaded on the same browser is a second application with the first one's storages: `TestHost(this, sessionStore, persistentStore)`.

## What a test does

```kotlin
val app = LibraryTestApplication(actions)
app.host.startAt("books?bk-unit=2")             // the history's first entry, and the application goes there

BookKeys(app).apply { bookId = 7L }.flip()      // a new entry
assertEquals("book?bk-id=7", app.host.history().current)
app.host.back()                                 // the browser's Back

app.host.hold()                                 // the calls off the turn wait: answers and reports alike
BookKeys(app).apply { bookId = 8L }.flip()
app.host.runHeldOffTurn(0)                      // one, off the turn; or runHeld(i) in this coroutine, runAllHeld()

TestDialogs.answer(app.dialogs, true)           // the confirmation on screen; closeAlert for an alert
```

## Classes

| Class | Responsibility |
|-------|----------------|
| `TestHost` | The client of an application under test (`ClientHost`). The calls off the turn of the actions run at once; after `hold()` they wait for the test (`runHeld`, `runHeldOffTurn`, `runAllHeld`, `heldCount`). The history: `history()`, `startAt`, `back`. Each scope on show is written as the remote host would write it, when a navigation is accepted and after each action: one that could not go to a client fails the test, naming the field. An answer that waited for an action's turn and fails past its guard (an `Error`) fails that action; a failure that comes when no action has the turn is left uncaught, and `runTest` fails the test with it. The storages are in memory, or the ones the test gives. The client's address is the one the test sets (`withClientAddress`). A ciphered value goes through the test's `decipher`, by default taken as it is sent. The clock is fixed at `NOW`, and the client's locale is `LOCALE` (`en-US`, UTC); an application whose actions run in process passes the address, the locale and the clock on to its runner (`LocalActionRunner(…, clock = { clock })`), so its actions read the same "now". Make it in the application's constructor. A file the user chose is one the test keeps on the application (`app.keepClientFile`). |
| `TestHistory` | The entries, the current one, and what each publication did (`PUSH`, `REPLACE`, `BACK`). An address that is the current one is no change; one that replaces goes back to the entry before when it is that address, and otherwise takes the current entry's place ([ADR 0132](../../../docs/adr/0132-an-address-may-take-the-place-of-the-current-history-entry.md)); one that replaces up to a place (`flipReplacing(upTo)`) takes the place of the entries just before the current one under it too, among the 32 before the current one at most, landing on the earliest of them, or going back to the entry before them when it is that address ([ADR 0144](../../../docs/adr/0144-an-address-may-take-the-place-of-the-entries-back-to-where-a-place-began.md)). |
| `TestViews` | The view of each scope, made by the factory of its class the first time a test asks for it. The views live as long as the registry. |
| `TestDialogs` | The confirmation or the alert on screen (`confirm`, `alert`), answered or closed as the user would (`answer`, `closeAlert`). Another dialog, or none, fails the test. |
