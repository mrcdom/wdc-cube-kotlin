# 0137. Presenters are tested on a test host

- **Date:** 2026-12-29
- **Status:** Accepted; amended by [0198](0198-what-a-presenter-keeps-for-itself-is-its-own-state.md) (the test host writes the scopes on show); amended by [0199](0199-an-answer-that-fails-fails-the-action-it-waited-for.md) (an answer that fails fails the action it waited for)

## Context

The WDC Store tests its presenters on an application of its own test code, `StoreApplicationMock`:

- a view mock per scope class, made the first time a test asks for it;
- the calls off the turn of the actions run at once;
- the dialog on screen answered or closed;
- storages in memory, a value the client ciphers taken as Base64, and a history that keeps nothing.

Another application would have to write the same. The history it publishes, with its replacements ([ADR 0132](0132-an-address-may-take-the-place-of-the-current-history-entry.md)), could not be tested at all. Since [ADR 0136](0136-the-client-is-one-host-and-the-framework-makes-the-remote-sessions.md), all of this is one `ClientHost`, which an application installs.

## Decision

**`framework-cube-test`, for an application's test scope, is the client of an application under test: a `ClientHost` that the test application installs.** It is multiplatform, with the targets of `framework-cube`, so an application tests its presenters wherever they run.

1. **`TestHost`**:
   - The calls off the turn run at once, each in a coroutine of its own, on the caller's thread until it first suspends; none of the caller's context goes with it, so not its turn. After `hold()`, they wait in the order they came, for the test to run them: `runHeld` (on the caller's thread), `runHeldOffTurn` (on another thread), and `runAllHeld`, which runs those not run yet, whatever order the test ran the others in. A delivery's reports go off the turn too, so they are held and run the same way.
   - The history: `startAt(address)` is the first entry and goes there, `back()` is the browser's Back, and each address the application publishes is recorded.
   - The storages are in memory. The test may give its own, so that a second application stands for the same page reloaded.
   - The client's address is the one the test sets.
   - A ciphered value goes through a function the test may give, by default taken as it is sent. The Store's mock gives Base64, so its login test still checks that the presentation deciphers the password.
   - The clock is fixed at `TestHost.NOW`, and the client's locale is `en-US`, UTC ([ADR 0133](0133-the-client-tells-its-language-and-time-zone.md)). A test sets others on the application.
   - The client's address and locale are the presentation's (`clientAddress`, `clientLocale`). An application whose actions run in process passes them on to its runner, as the Store's mock does.
2. **`TestHistory`** keeps the entries as a browser does. An address that is the current one is no change. One that replaces goes back to the entry before when it is that address, and otherwise takes the current entry's place. Any other is a new entry, and the entries after the current one are gone. Each change is `PUSH`, `REPLACE` or `BACK`. It has no Forward, so the entry before is the one in the list.
3. **`TestViews`**: the view of each scope, made by the factory of its class the first time a test asks for it.
4. **`TestDialogs`**: the confirmation or the alert on screen, answered or closed. Another dialog, or none, fails the test.

The module takes no test library: a failure of the test is an `AssertionError`. A view asked for a scope class with no factory is a mistake of the test's setup, an `IllegalStateException`.

The Store's mock runs on it. Its views, its calls off the turn, its dialogs and its storages are the module's, and what is left is the Store's views and helpers.

## Where it differs by platform

- **`TestViews` is not weak on the scope.** Common code has no weak map. The views live as long as the registry, which is a field of the test's application, so they go with the application rather than with each scope.
- **A held call is a suspending function**, so `runHeld`, `runHeldOffTurn` and `runAllHeld` suspend, and give the call's failure to their caller. `startAt`, `back`, `answer` and `closeAlert` suspend because a navigation and an event do.
- **The locale is set as the host is made.** `setClientLocale` is an action, and the host runs it at once, so the host is made in the application's constructor, when no action can be in progress; made while one is, it is refused. A failure of the action is the constructor's. `clientLocaleChanged` runs then, before the subclass's own fields are made.
- **The clock fixes no time zone.** The zone comes from the client's locale, so a test that sets another locale gets that zone too.

## Consequences

- An application tests its presenters with a test subclass of its application that installs a `TestHost` and registers its view mocks. It no longer writes the client's hooks.
- The Store's presentation tests run with a fixed clock and locale, as any test application does, and its history is recorded.
- The Store's actions, run in process by the mock, now get the client's address and locale the host stands for.
