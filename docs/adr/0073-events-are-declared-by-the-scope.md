# 0073. Events are declared by the scope, and the presenter binds them

- **Date:** 2026-12-22
- **Status:** Accepted. Amends [0004](0004-actions-are-guarded-scope-fields.md). Note ([0087](0087-the-handshake-carries-no-ping.md)): the Java framework no longer has a protocol `ping`; its keep-alive is event 2, bound unguarded, as here. Note (2026-12-23): Java's events now go through the presenter's `onActionFailure`, and a released Java presenter unbinds them and runs nothing. Since [0078](0078-the-core-reads-as-the-java-one-in-five-small-points.md), Kotlin has `EventOf3`; since [0081](0081-the-stores-screens-and-schema-read-as-the-java-ones.md), the login's form names are `p.userName` and `p.password`; since [0086](0086-the-remote-views-contract-is-generated-from-the-scopes.md), the Kotlin clients' event codes are generated. The delegate is now `prop`/`keptProp` ([0085](0085-one-name-for-each-public-concept-in-both-frameworks.md)).

## Context

Since [0004](0004-actions-are-guarded-scope-fields.md), an action was a plain `var` of the scope (`var onBuy: Action = Action.NOOP`), and the presenter assigned it, with the event code a remote view fires it by and how to read its values: `scope.onBuy = action(1) { onBuy() }`, `row.onModifyQuantity = actionOf(2, FormParam.int("p.quantity"), target = row) { … }`. So:

- The contract of a scope with its remote client (which codes it takes, and the values each carries) was written in the presenter, away from the scope it belongs to, and a segment's needed a `target`.
- A value the event could not carry in its form data came by sync into a field of the scope, and the action read it from there. The login's password was such a field (`var password by field(null, sent = false)`): deciphered on sync, it stayed in the scope after the sign-in, for as long as the login lived.
- The Java framework already declares the events in the scope (its ADR 0045): the two frameworks are to be the same architecture.

## Decision

**The scope declares each event as a `val`**, with its code and how it reads each value from the form data:

```kotlin
// CartItemScope
val onRemove = event(1)
val onModifyQuantity = eventOf(2, FormParam.int("p.quantity"))

// LoginScope
val onEnter = eventOf2(1, FormParam.asString("userName"), FormParam.ciphered("password"))
```

`event`, `eventOf` and `eventOf2` make an `Event`, an `EventOf<T>` or an `EventOf2<T, U>` (`ScopeEvent`), which are an `Action`, an `ActionOf<T>` and an `ActionOf2<T, U>`: the views call them as before (`scope.onRemove()`). A scope refuses a code declared twice.

**The presenter binds a body to each event**, once, with `bind` (a member extension of `AbstractPresenter`): `scope.onBuy.bind { onBuy() }`, `row.onRemove.bind { askToRemove(productId) }`. There is no code and no form name in the presenter. Binding an event twice fails. The bound body is guarded as before ([0004](0004-actions-are-guarded-scope-fields.md)): it runs as an action of the application, a failure it did not handle goes to the presenter's `onActionFailure`, and the address is republished at the end. `bindUnguarded` binds a body with no guard and no republishing (the remote browser's keep-alive). The codeless `action { … }`, `actionOf { … }` and `actionOf2 { … }` remain, for an entry point no client fires (the answer of a load, a clock's tick).

**`Scope.dispatch(code, formData)` reads the event's values and runs it.** A code the scope does not declare, an event no presenter bound, and a value that does not convert are the client's mistake: a `ClientInputException`, read before the guard runs, which the remote host discards ([0026](0026-what-a-remote-client-gets-wrong-is-discarded.md)). The event's body is read once, so an unbinding that comes meanwhile does not leave it half run. An unbound event called by a local view does nothing (a line in the debug log, which never shows the values: one may be a password).

**A value the client ciphers is an argument, never a field.** `FormParam.ciphered(name)` has the application decipher it with the key of the connection (`CubeApplication.decipherClientValue`, which only the remote host implements; any other application refuses it). It reaches the body as the event's argument, and no scope holds it: the Store's login has no `password` field any more. A local view hands the plain value: `scope.onEnter(userName, password)`.

**A released presenter runs nothing.** The guard runs nothing once the presenter is released, as the answer of a `Delivery` is not applied: a click on a screen that is gone, or one that waited for its turn behind the navigation that left it. Releasing a presenter also unbinds the events of its own scope that it bound, so that a scope it does not own outright (the root presenter's, kept by the application, [0072](0072-the-root-of-the-place-tree-is-a-presenter.md)) takes the bodies of the next presenter. A segment or a row is made by its presenter and goes with it: its events stay bound, and their guard runs nothing. A presenter that binds the events of a segment it did not make is not supported (the next presenter's `bind` would fail).

## Consequences

- On the server, the scope is the one place where an event's code and the names of its values are written, next to the field the view calls; the presenter binds what it does and reads the same for every technology. The clients still write the codes by hand (`const ON_ENTER = 1`): Kotlin has no generator of the clients' contract, as Java's `GenerateViewContract` is.
- The password the user types lives only as long as the sign-in call: no scope, journal, JSON write or log line sees it.
- A released presenter's events do nothing: a view still on screen after its presenter went (a stale click) runs nothing. A remote client that fires an event of the presenter's own scope makes a `ClientInputException`; one of a segment runs nothing.
- An event's field cannot be reassigned (`val`), and an event cannot be bound twice.
- The views changed only where they wrote the password into the scope: the four local login views now pass it to `onEnter`. The wire did not change: the remote client still sends the user name and the ciphered password as form fields of the view.

### Where Kotlin differs from Java

- **The guard is the presenter's.** In Java the event runs the application's guard (`alertUnexpectedError`), found up the scope's owners when it runs, so a presenter cannot handle its events' failures; here `bind` is a member of the presenter, and a failure goes through its `onActionFailure`, as an action's always did. This is the solution both should have (reported to Java).
- **Unbinding on release** exists only here; in Java, outside an accepted navigation only the application's release lets presenters go, and a root scope kept by the application is reported as a case to look at.
- **`bindUnguarded`**: Java's keep-alive is a protocol `ping`, handled before any event (its `BrowserScope` declares an event 2, bound guarded, that its clients do not send); here the keep-alive is event 2, bound unguarded.
- **The login's form names** are `userName` and `password` here, `p.userName` and `p.password` in Java's Store: a difference of the two Stores' view contracts, left for the final comparison of the two frameworks.
- **A released presenter runs nothing** here; in Java an event's guard does not look at the presenter.
- Java generates its clients' event codes from the declared events (`GenerateViewContract`, `DeclaredEvents`); Kotlin's clients write them by hand.
- Java also has `EventOf3`; no Kotlin scope needs three values.

## Alternatives considered

- **Keep the actions as `var`s bound with their codes in the presenter**, and only clear the password after the sign-in: smaller, but the contract stays in the presenter, the password still passes through the scope (and its journal), and the two frameworks keep two designs.
- **The event guards itself with the application's guard**, as in Java: no member extension needed, but a presenter could not handle the failures of its own events.
