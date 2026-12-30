# 0119. A presenter shows its scope in its parent in one call

- **Date:** 2026-12-24
- **Status:** Accepted. Amended by [0139](0139-the-intent-names-where-the-navigation-goes.md): `showScope` takes the place to name with no default, since during a navigation the intent's place is the target, not the step.

## Context

Since ADR 0108, every presenter put its scope in the slot its parent offered with `keys.parentSlot.setScope(scope)`, and every parent offered one with `keys.parentSlot = contentSlot`. A presenter never does anything else with the slot: it reads it only to hand it the scope. The property made each presenter go through the slot to do the one thing it ever does with it.

## Decision

- **`CubeIntent.showScope(slotName, scope, place = this.place)`** hands the scope to the slot offered under that name. Without one it fails with `IllegalStateException`, `"<place>: no slot was offered by its parent"`, as in ADR 0108. The place named is the intent's by default, which a navigation sets to each step's place before that step runs; keys pass their own, so the message is tied to the keys' level and not to a field of the intent that changes.
- **The keys give it to their presenters as `showInParent(scope)`**, and offer a slot with `withParentSlot(slot)`, which returns the keys. The keys are the only ones that know the slot's name. The `parentSlot` property is gone from the WDC Store's `RootKeys` and the TodoMVC keys of the framework's tests.

```kotlin
keys.showInParent(scope)                          // a presenter, in applyParameters
HomeKeys(app, intent).withParentSlot(contentSlot) // a parent, for the level below
```

## Consequences

- A presenter's `applyParameters` shows its scope in one call; nothing outside the keys reads the slot.
- The failure without a slot keeps its text, and `OwnerSlotTest` still checks it for the five Store presenters. `CubeIntentSlotTest` covers `showScope`.
- The default argument for the place is the Kotlin form of a second overload.
- The starter, still on 0.5.0, takes the new form when it moves to 0.6.0.
