# 0108. A presenter's slot is required

- **Date:** 2026-12-24
- **Status:** Accepted; amends [0095](0095-the-store-takes-the-better-form.md)

## Context

A presenter shows its scope in the slot its parent offers: the parent puts it in the intent (the keys' `parentSlot`) in the same navigation, before the child's `applyParameters` runs. The slot is an attribute of the intent, an object in memory, and never comes from the address.

The keys still declared it as `ScopeSlot?`, and each presenter of the Store handled the `null` its own way. The Home and the sign-in refused the navigation (`return false`); the product, the cart and the receipt went on with `ownerSlot?.setScope(scope)` and accepted a navigation that showed nothing. A review of 2026-12-24 first proposed that all of them refuse. But the only way to get no slot is a parent that forgot to offer one, a mistake in the code. Refusing hides that mistake: the navigation is undone without a word, and nothing says why.

## Decision

- **The keys' `parentSlot` is a `ScopeSlot`, not nullable.** Reading one that no parent offered fails with an `IllegalStateException` that names the place: `cart: no slot was offered by its parent`. It is the one getter of the keys that throws; the others read the address, which is input from outside, and return `null` for what is not usable.
- **No presenter handles a missing slot.** The `ownerSlot` fields go: a presenter reads the slot where it puts its scope, `keys.parentSlot.setScope(scope)`, on every `applyParameters`, as a reused presenter must. The Home's `if (ownerSlot == null) return false` goes, and so does the sign-in's `return ownerSlot != null`.
- The TodoMVC screens of the framework's tests take the same form.

## Consequences

- A parent that forgets the slot makes the navigation fail, and the composition is given back (`CubeNavigation.rollback`). Where the error ends up depends on what started the navigation:
  - an event of a presenter: `onActionFailure`, by default the unexpected-error alert, which the Store logs and shows;
  - a host's `launchNavigation` (the first navigation, an address the browser changes): the same alert, through `launchAction`;
  - the start of a remote session: the error log, and the session is not made (the socket closes with 1011);
  - a remote browser's start or history event: a warning in the log, and no alert (since [0111](0111-a-failed-browser-navigation-is-shown.md), the alert).
- `OwnerSlotTest.aNavigationThatOffersNoSlot_failsNamingThePlace` checks the error and its text for the sign-in, the Home, the product, the cart and the receipt, by applying each presenter without a slot.
- A test that runs `applyParameters` on its own offers a slot, as a parent would.
- The point of [0095](0095-the-store-takes-the-better-form.md) that the sign-in returns whether it has a slot no longer holds.
- The framework's public API does not change: the slot's key is the Store's.
