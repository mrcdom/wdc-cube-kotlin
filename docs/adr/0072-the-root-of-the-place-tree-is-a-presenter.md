# 0072. The root of the place tree is a presenter

- **Date:** 2026-12-22
- **Status:** Accepted. Amends [0003](0003-places-declared-by-keys-classes.md), [0040](0040-a-failed-navigation-is-undone-not-walked-back.md) and [0042](0042-what-a-failed-navigation-cannot-undo-waits-for-its-commit.md). Note (2026-12-23): the Java Store now does the same, its application keeping the root scope and the dialogs, and a released Java presenter lets its events go.

## Context

The root of the place tree was the application itself. `CubeTreePlace.ROOT` had no presenter, id -1 and an empty name, and it was not a step of any path. Instead, `CubeApplication.applyParameters(intent, initialization, deepest)` ran before the first step of every navigation. The Store's `RootPresenter` extended `CubeApplication` and implemented `PresenterBase`, so it was both the application and the presenter of the page frame.

That made the root a special case everywhere:

- The root had none of what a presenter has: a `Delivery` (a load off the turn), a dialog it asks for, `isReleased`.
- The navigation had to bind the application's scope by hand when it started, so that a failure would undo what the root changed. It also had to remember whether the application had had its first `applyParameters` (`appliedBefore`), so that a first navigation that failed left the next one as the first ([0042](0042-what-a-failed-navigation-cannot-undo-waits-for-its-commit.md)).
- The remote host had to tell the root apart from every other place, and could not name it in an address.

In Java, the root is a presenter like the others. `CubePlace.root("public", RootPresenter::new)` declares it, it is the first step of every path, and `StoreApplication` is the application.

## Decision

- **The root is a place like the others, with a presenter of its own.**
  - `CubeTreePlace.root(name, factory)` makes one: its name is checked like any other, and it gets the next id.
  - `CubeTreePlace.ROOT` is gone.
  - Every path starts with the root (`path`), and `place.root` is the root of its tree.
- **The root is the first step of every navigation.** The navigation creates its presenter, reuses it, and releases it on a failed first navigation, as it does for any other step. `CubeApplication.applyParameters` is gone, and so are the hand-made binding of the application's scope and `appliedBefore`. A first navigation that fails releases the root presenter it made, and the next one makes another, with `initialization` again.
- **The application lists exactly one root.** `CubeApplication(places)` refuses a list with no root or with two (unless the list is empty), a repeated name, and a place of another tree. `rootPlace` is the root, and `placeOf` falls back to it for a name it does not know. `flip(place)` refuses a place of another tree.
- **The Store, as in Java:**
  - `StoreApplication` (package `br.com.wdc.store.presentation`) is the application. It holds the session, the user, the cart, the dialogs and the page frame's state (`rootScope`).
  - `RootPresenter` is the root's presenter, at `RootKeys.PLACE = CubeTreePlace.root("public") { app: StoreApplication -> RootPresenter(app) }`. It resumes the session on the first navigation. When the root itself is the target, it goes on to the restricted area. Otherwise, it offers the first level its content slot.
  - `StoreApplication.PLACES` lists the root too.
  - The platform applications follow the name: `RemoteStoreApplication`, `IosNativeStoreApplication`, `AndroidNativeStoreApplication`, the private `*StoreApplication` of the Compose and native web entry points (`JsStoreApplication` among them), and `StoreApplicationMock` in the tests.
- **The root's scope is the application's (`StoreApplication.rootScope`).** In Java, `RootPresenter` makes its own `RootScope`, and the dialogs are its own too. Here the application keeps both, and the root presenter presents the application's scope:
  - A view layer binds the root view before the first navigation: `RenderSlot(app.rootScope)` in Compose, `RenderSlot { scope = app.rootScope }` in the native web, `viewOf(app.rootScope)` on Android and iOS, and the remote host's content.
  - The unexpected-error alert reaches the screen while no navigation has been accepted yet, which also happens after a first one that failed. In Java it is dropped then, because there is no root presenter.
  - `app.dialogs` always exists, one per application. A dialog still needs a live presenter that asks for it and an accepted navigation, as before.
  - Java is asked to do the same (relato 8.33).
- **A released presenter unbinds the event codes it bound.** The root's scope outlives its presenter: a failed first navigation releases the root presenter, and the next one makes another on the same scope. A scope refuses an event code bound twice, so the released presenter's codes go with it (each `bind` of `AbstractPresenter` takes its body back when the presenter is marked released: `unbindOnRelease`, `unbindBody`), and an event never reaches a released presenter. `RootOnTheAppsScopeTest` covers it.

## Consequences

- The root is a presenter like any other. It can start a `Delivery`, ask for a dialog, and be checked with `isReleased`. The navigation has no special case for it. The remote host still gives an address that names no place the application's root, to sign it.
- Two behaviors change with it:
  - A redirect started from inside the root's `applyParameters` reuses the root presenter, with `initialization = false`. Before, the application's `applyParameters` ran again with `initialization = true`. The Store resumes the session once either way (`resumeSession` runs once).
  - A root that returns `false` without redirecting commits the root alone: `lastPlace` and the address become the root's (`public`). Before, it committed an empty composition.
- Before any commit, the remote and web hosts publish the root's address (`public?sign=…`) where they published `?sign=…`.
- Place ids come from one counter of the process, in the order places are made. When `StoreApplication.PLACES` makes them, as the Store does first, they start with the root: `public` 0, `open` 1, `login` 2, `restricted` 3, `home` 4, `cart` 5, `product` 6, `receipt` 7.
- An address that names no place goes to the root, as before. The root's own name, `public`, also reaches it.
- The class that was the application and the root presenter is now split in two. The code that reached the root scope (`app.scope`) now reaches `app.rootScope`.
- An application made with no places (the constructor's default) cannot navigate: `rootPlace` fails, with a message that says so.
- `CubeTreePlace.ROOT`, `CubeApplication.applyParameters` and the Store's `getRootPlace()` are gone from the public API. `rootPlace` takes the place of `getRootPlace()`. Part of 0.6.0, which has not been released.
