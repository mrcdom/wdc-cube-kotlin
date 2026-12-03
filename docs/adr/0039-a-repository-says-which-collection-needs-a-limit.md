# 0039. A repository says which collection needs a limit

- **Date:** 2026-12-03
- **Status:** Accepted (amends [0030](0030-the-row-cap-holds-for-collections.md))

## Context

[0030](0030-the-row-cap-holds-for-collections.md) made the row cap hold for the collections of a row: a collection asked without a limit that held more than 1000 rows was refused. To know that, the query builder wrapped every such collection's aggregation in a count — `CASE WHEN COUNT(*) > 1000 THEN <the count> ELSE <the rows> END` —, and the reader of the collection refused a number where the array should be.

That made every collection of every model pay for a rule that only some collections need. A collection that cannot grow (the addresses of a customer, the lines of a fixed form) was counted all the same, and a collection that can grow was answered whole up to 1000 rows and then refused at 1001 — a projection that worked until the data grew. And the builder decided it alone, though it knows nothing about how a model's data grows.

[0038](0038-an-entity-met-again-is-not-the-same-rows.md) already put the knowledge of the model where it is: in the repository a query starts from, in a check of the projections it is asked for.

Two things about how the SQL of a collection is made came up at the same time. The slice of a collection (its `limit` and `offset`) was an `IN` over the child's primary key — the rows were read to choose the keys and read again, one by one, by key —, the only form H2 takes. And PostgreSQL does not index a foreign key on its own, so every purchase read with its items scanned the whole table of items.

## Decision

**The SQL of a collection counts nothing.** Without a limit, a collection comes whole. A `limit` above the cap is still refused.

**The repository says which collection needs a limit**, in its projection check, with `RowCap.requireLimit(collection, name, max)`: a collection that is projected must then come with a limit of at least 1 and at most `max`, or the projection is refused (`InvalidRequestException`, 400). It is the caller's to page it with the offset. In the WDC Store, the items of a purchase must be asked with a limit of at most `PurchaseRepository.MAX_ITEMS` (1000): nothing bounds how many items a purchase has. The data policy's default shape and the presentation's projections ask for them that way.

**The slice is the best each database takes.** Where a derived table may refer to the parent row (`JsonDialect.supportsCorrelatedDerivedTable`: PostgreSQL), the rows are filtered, ordered and cut in a derived table and aggregated from it — read once. H2, up to 2.5.252, takes neither that nor `LATERAL`, and keeps the `IN` over the primary key, which there needs a single-column key.

**Each foreign key has its index** (`DBCreate`, and `Migration_0014_ForeignKeyIndexes` for databases from before): the purchases of a user, the items of a purchase, the items of a product, the sessions of a user. The intent secret of a user needs none: its key is the user.

## Consequences

- A projection that asks for the items of a purchase without a limit is refused, however few the items are: the rule does not depend on the data, so it does not start failing when the data grows.
- A collection no repository asks a limit of comes whole, of any size. That is the model's call, made where the model is known; a repository that forgets it leaves the collection unbounded, as with the projection checks of 0038.
- 0.5.0 answered a collection without a limit of up to 1000 rows in every model, and refused it past that. Now every model answers it whole unless its repository requires a limit — breaking for whoever relied on the refusal.
- On PostgreSQL a sliced collection no longer needs its table to have a primary key; on H2 it still does.
- A test renders the SQL of a sliced collection for each dialect and checks its shape; the comparison of a new and a migrated schema covers the indexes.

## Alternatives considered

- **Keep the count in the SQL:** a rule the builder applies to every collection, paid by all of them, and a projection that stops working when the data grows.
- **A cap per mapping, declared on the relation:** the same knowledge in another place, but read by the builder for every query. The projection check already runs for every query a repository starts, and says the rest of what the repository knows.
- **`LATERAL` on PostgreSQL** in place of the correlated derived table: the same plan, and a form H2 does not take either; the derived table keeps one form for the dialects that may refer to the outer row.
