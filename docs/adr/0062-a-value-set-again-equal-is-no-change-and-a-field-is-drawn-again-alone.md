# 0062. A value set again equal is no change, and a field is drawn again alone

- **Date:** 2026-12-22
- **Status:** Accepted; amends [0061](0061-a-scope-goes-as-a-patch-of-what-changed.md). Follows the Java framework's ADR 0056 ("A value set again equal is no change, and a prop is drawn again alone"). Since [0086](0086-the-remote-views-contract-is-generated-from-the-scopes.md), Kotlin generates a view contract too; the structure test still finds the scopes in the presentation's sources. Since [0096](0096-the-core-and-the-remote-view-follow-javas-on-what-is-not-platform.md), `touch` and `setSilently` refuse a field of another scope; since [0101](0101-a-dialogs-answer-is-guarded-and-the-journal-ends-at-the-commit.md), `touch` marks the field as being stamped first and `setSilently` refuses a field that ever held a scope

## Context

Since [0061](0061-a-scope-goes-as-a-patch-of-what-changed.md), a scope goes as a patch of the fields changed since the view last wrote it. A field changes when it is given a value that is not `==` to the one it holds. Two cases still sent more than what changed:

- **A structure with no value equality.** The structures the Store's scopes carry (`ProductInfo`, `PurchaseInfo`, `ReceiptForm`, `ReceiptItem`) were plain classes, compared by identity. A list loaded again with the same data was a different value, and went to the client again. After a purchase, the Home loads its products again (`HomePresenter.onCartCommited`): the whole list went out, unchanged.
- **A redraw with no different value.** The only way to draw a value again without changing it was `Scope.changed()`, which sends the whole scope.

## Decision

- **The structures a scope carries are equal by value.** The four are `data class`es with `val` properties, built by their `of(...)` functions. A list a field holds is already compared by its items (a field keeps a frozen copy, which is a `List`). `ScopeStructEqualityTest` fails when a structure a scope carries compares by identity. It finds them through the scopes: every class of the presentation's sources that extends `Scope`, the `ScopeValue` types its public getters name (inside lists too), what those carry in turn, and the scope types they name. It cannot see a type the signature erases: a struct held as `Any?`, or the `M` of a generic scope (the framework's dialogs, whose message is the Store's `Message`, found through `RootScope.errorMessage` and `ScopeError<Message>`). A structure no scope carries keeps its identity: the cart's `CartItem` stays inside the `CartManager` and is changed in place.
- **`Scope.touch(property)` draws one field again.** It stamps that field and asks for the repaint, with the value it holds: for the same value shown again, or a change inside a value that the assignment could not see. A remote client gets that field alone. Nothing is journaled, since the value does not change. It takes the property, as `setSilently` does (`scope.touch(scope::notice)`), looked up by name, and refuses a name that is not a field of the scope; unlike `setSilently`, it also takes a field that holds scopes. As a set, it belongs to the thread that changes the field: a touch and a set of the same field on two threads at once may leave the new value with the older tick ([0061](0061-a-scope-goes-as-a-patch-of-what-changed.md)).
- **`Scope.changed()` is for what no field holds.** A change a field can name is drawn with `touch`.

## Consequences

- A load that brings back what the screen shows changes no field: the scope has nothing to patch.
- A value shown again costs its field, not the scope.
- The Store has no use for `touch` today: it calls `changed()` nowhere, and the toast shown again with the same message is told apart by `RootScope.errorSeq` ([0041](0041-an-unexpected-error-is-a-counted-toast.md)). The Java Store touches its session-ended message; the Kotlin Store shows none. `touch` is the framework's answer for an application without such a counter.
- Tests:
  - `ScopePatchTest.aTouchedField_goesAlone_withTheValueItHolds`;
  - `ScopeStructEqualityTest`: every structure a scope carries is equal by value; a list of equal products loaded again is no change; a product whose price changed is one;
  - `StoreWorkflowTest.aPurchase_loadsTheProductsAgain_andTheSameProductsAreNoChange`.
  - Without the `data` of `ProductInfo`, the structure test and the workflow test fail; that is also what shows the workflow test's reload happens (an equal list kept is not told apart from no reload).

## Differences from the Java framework

- Java's `Prop.touch()` is a method of the prop. A Kotlin field is a property delegate with no handle of its own, so `touch` is a method of the scope that takes the property, as `setSilently` does.
- The Java test finds the structures through its generated view contract; Kotlin has none, so the test reads the scopes' getters.

## Alternatives considered

- **Compare each field with the JSON last sent, per view.** It would also catch a value that goes and comes back between two writes, but keeps a copy of every scope of every session and serializes the whole scope on every change, as [0061](0061-a-scope-goes-as-a-patch-of-what-changed.md) found. Value equality catches the case that happens, a load that brings the same data, without either cost.
- **Data classes with `var` properties.** They keep the mapping code as it was, but a value whose `hashCode` changes after it is stored is a trap, and nothing changes these structures after they are built.
