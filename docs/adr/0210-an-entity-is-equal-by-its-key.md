# 0210. An entity is equal by its key

- **Date:** 2027-01-02
- **Status:** Accepted; brings back, with another role, a name that [0047](0047-the-repositories-are-not-served-over-http.md) removed.

## Context

An entity had no `equals`: two instances read from the same row were different. `ChangedColumns.changed` compares a field's values with `equals` (an array by content), so a relation read twice, with the same entities, always counted as a change. A repository that did not compare the ids by hand deleted and inserted again the rows of a relation nobody had touched.

In Kotlin an interface cannot define `equals`, so each entity would write its own, or extend a class that does.

## Decision

- **`KeyedEntity`, in `framework-domain`, is the base class of an entity**, which answers its `key`: `override val key get() = id`. A key of more than one field is a value with an `equals` of its own, a data class.
- **Equal means the same class and the same key.** Whatever else the two hold is not compared. `equals` and `hashCode` are `final`, so no entity changes the rule.
- **Without a key, an entity is equal only to itself:** two new entities are not the same one. An entity answers `null` while any field of its key is missing.
- **The hash is one for the whole class.** A new entity gets its key at the insert. A hash made from the key would change then, and a set that held the entity would no longer find it, with no error.
- The four entities of the WDC Store extend it.

## Consequences

- `ChangedColumns` sees no change in a relation with the same entities in the same order, nor in what those entities hold. A list of entities the owner edits with itself (an order's items) is compared by their values, through a function of the owner.
- A set of many entities, or a map with them as keys, is slow: all of them fall in one bucket. The key of such a map is better the id.
- A scope's field, and a presenter's `state`, take a value equal to the one they hold as no change ([0062](0062-a-value-set-again-equal-is-no-change-and-a-field-is-drawn-again-alone.md)). An entity kept there, read again, would leave the old one in place. A presenter holds the structures the actions answer, never an entity.
- `KeyedEntityTest` shows the rules, and `ChangedColumnsTest` a relation read twice.

## Alternatives considered

- **A hash made from the key:** fast with any number of entities, and wrong for one put in a set before its insert.
- **Leaving each repository to compare the ids:** it works, and is easy to forget. The data stays right, so nothing shows that the update writes more than it has to.
