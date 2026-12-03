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

In one model the rule happened to be right. In the WDC Store, the items of a purchase are the way back of an item's purchase: a customer with one purchase of N items could ask for the items, each with its purchase and all its items — N×N rows, with the products' images — and, in process, follow that way round again from there, each turn multiplying the rows of the one before. That has to stay refused. But what makes it a repetition is the meaning of those two relations, which the Store knows and the library does not.

## Decision

**The builder refuses no collection for the entity it is asked from.** A projection may reach the same entity any number of times, through any relations, and each place is read as what its relation says. The check, and the path of mappings the builder kept for it, are gone. The builder bounds no depth either.

**The repository a query starts from checks the projection it is asked for.** A mapping takes a projection check (`JsonQueryBuilder.setProjectionCheck`): before a query that starts from it is built, the check receives the projection and refuses what must not be asked (`InvalidRequestException`, 400). It is a fixed rule of the repository, which knows the shape of what it delivers: which relation is the way back of which, which nesting is a repetition, which way round has no end. A repository whose entities allow a projection that must not be built says so there, and then that projection cannot be asked — so there is no depth left to bound.

**Asking for what cannot be given is an error.** The check does not change the projection: it does not trim what makes no sense and answer the rest.

The check is the root's: where the mapping is reached as a relation, the query started from another repository and follows that one's check, so a shape that can start from several repositories is checked in each. In the Store, the repository of items refuses an item's purchase with its items, and the repository of purchases refuses the items of a purchase with that purchase's items again. Refusing the first turn of the way round leaves no second one.

The rest of 0030 stands: the cap holds for each collection, a collection comes in the child's default order, and a page past `Int` is an empty page.

## Consequences

- In the Store, item → purchase → items is refused with 400 as it was, and so is purchase → items → purchase → items in process; the texts say that in place of "a collection asked again from inside one of its own elements". A model like the operators' declares no check and is answered.
- The protection is as good as the checks the repositories declare. A repetition, or a way round, that no repository refuses is answered: the library no longer guesses one, and does not stop a nesting however deep. A model with relations that go round is to be looked at when its mappings are written.
- Nothing 0.5.0 answered is refused now. What 0.5.0 refused by the old rule is answered unless a check refuses it: a repository that relied on the refusal declares it, in every repository the shape can start from.
- The check runs for the queries a mapping starts with `select(projection, where)`, `fetchOne` or `fetchToList`, when a projection is given. The default projection (none given) has the mapping's own fields and no collection. Code that builds a query context by hand and calls the builder's lower methods builds a piece of someone else's query, and no check runs; nothing in this repository does that.
- The tests have an entity that refers to itself, read through a to-one relation and a collection of the same entity, both ways round and three collections deep, and a check that refuses, changes nothing in what it lets through, and is the root's.
- A projection built in process as a cycle of objects recurses without end, as it always did: a projection is a finite tree.

## Alternatives considered

- **Compare the relation instead of the entity** (the same collection of the same mapping asked again): still wrong for an entity that refers to itself — the records an operator changed, each one's manager, and the records each manager changed go twice through the same collection, for different rows.
- **Let a collection declare its way back**, and have the builder refuse collection → way back → the same collection: exact about that one repetition, but it says only that. A check of the repository says it and whatever else the repository knows about its data.
- **Bound how deep collections nest** (two, say, whatever the entities): it was implemented and withdrawn. With the repositories refusing the projections their models cannot afford, the depth that was the problem cannot be asked, and a fixed number would refuse honest projections of other models while not stopping the N×N case, which is one collection deep.
- **Let the repository rewrite the projection** (trim what makes no sense and answer the rest): the caller would get less than it asked for without being told. Refused, not cut, as with the row cap.
- **A budget of rows for the whole query:** a bound on volume that needs no knowledge of the model. The database would have to count across the nesting; left for if the checks prove not enough.
