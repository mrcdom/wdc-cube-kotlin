# 0038. An entity met again in a projection is not the same rows

- **Date:** 2026-12-02
- **Status:** Accepted (amends [0030](0030-the-row-cap-holds-for-collections.md))

## Context

[0030](0030-the-row-cap-holds-for-collections.md) made the row cap hold for the collections of a row, and added a second rule: a collection was refused when asked "from inside one of its own elements" — item → purchase → items —, because every element would repeat the whole collection.

The query builder cannot see that. A relation is declared with the mapping of the entity it leads to and a condition the builder does not read, so the builder does not know which relation is the way back of which. What it checked was different: the collection was refused when the row asking for it had been reached through a to-one relation and the **mapping of the collection's elements** was anywhere on the way down from the root, the root included.

That takes an entity met again for the same rows, and it is wrong whenever the same entity stands for different things. All of these were refused:

- **An entity that refers to itself.** An operator's record names the operator who last changed it. "This operator, who changed it, and the records that one changed" is operator → operator → operators: three places for the same entity, none of them a repetition.
- **One row and its siblings.** "This item, its purchase, and the items of that purchase" asks for the items bought together with one item — refused even for a single item, because the root of the query counted as a step of the way.
- **Two relations to the same entity.** A document's author and its reviewer are both users; "this document, its reviewer, and the reviewer's documents" does not ask for the document's own collection.

The rule did bound something, by accident. Where every way round a model goes through a to-one relation and back into a collection of an entity already on the way — purchase → items → purchase → items —, refusing the second collection kept a query to one collection deep. Without it such a projection could go round any number of times, each turn multiplying the rows of the one before: a purchase of 20 items read six turns deep is 64 million items. The library has to bound that for every model, and cannot do it by the name of the entity.

(The WDC Store's REST API was never open to it: its codecs carry an item inside a purchase without the item's purchase, so the deepest a client can ask for is item → purchase → items. A query made in process, and another application's codecs, have no such limit.)

## Decision

**The builder refuses no collection for the entity it is asked from.** A projection may reach the same entity any number of times, through any relations, and each place is read as what its relation says. The check, and the path of mappings the builder kept for it, are gone.

**What is bounded is how deep collections nest**: on one way down a projection, at most `RowCap.MAX_COLLECTION_DEPTH` collections — two: a collection, and one more inside each of its rows. A deeper one is refused (`InvalidRequestException`, 400). The count is of collections, whatever their entities, and to-one relations on the way neither count nor reset it; collections side by side are not inside one another. A mapping whose queries need more says so where it is declared (`JsonQueryBuilder.setMaxCollectionDepth`); it is the root mapping's number that holds for a query.

The rest of 0030 stands: the cap holds for each collection, a collection comes in the child's default order, and a page past `Int` is an empty page.

## Consequences

- With the default, a query brings at most the cap to the third power: its rows, a collection in each, and a collection in each row of that. That is a bound, not a small number; a mapping that needs less sets a smaller depth.
- A projection that repeats a collection from each of its elements is answered, with the repetition it asked for, while it is within the depth.
- A projection with three collections nested, which 0.5.0 answered when none of them met its entity again, is now refused: breaking for whoever had one.
- The texts that said a collection "asked again from inside one of its own elements" answers 400 no longer say it.
- The tests have an entity that refers to itself, read through a to-one relation and a collection of the same entity, both ways round, and the depth at its limit, past it, and changed by the mapping.
- A projection built in process as a cycle of objects (a row whose relation is the row itself) recurses without end, as it always did: a projection is a finite tree.

## Alternatives considered

- **Compare the relation instead of the entity** (the same collection of the same mapping asked again): still wrong for an entity that refers to itself — the records an operator changed, each one's manager, and the records each manager changed go twice through the same collection, for different rows.
- **Let a collection declare its way back** (the to-one relation of the element that leads to its owner), and refuse only collection → way back → the same collection: exact about repetition, but a new piece of every mapping, and it bounds no other way of nesting.
- **Only remove the check:** leaves a model with a way round open to any depth, in process and wherever the codecs allow it.
- **Bound the whole depth of a projection** (to-one relations and collections together): protects the builder's recursion, but to-one relations do not multiply rows; a number low enough to bound the volume would refuse ordinary projections.
- **A budget of rows for the whole query:** the exact bound on volume. The database would have to count across the nesting; left for when the depth is not enough.
