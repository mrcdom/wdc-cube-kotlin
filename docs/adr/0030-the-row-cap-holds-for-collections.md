# 0030. The row cap holds for the collections of a row

- **Date:** 2026-12-01
- **Status:** Accepted; amended by [0038](0038-an-entity-met-again-is-not-the-same-rows.md), which withdraws the refusal of a collection asked from inside one of its elements, and by [0039](0039-a-repository-says-which-collection-needs-a-limit.md), which withdraws the refusal of a collection without a limit over the cap

## Context

`RowCap` bounds what a query returns: at most 1000 rows, a larger `limit` refused, and a query without one refused — not cut — when it would bring more. It bounded the rows asked for, not what came inside them: a collection of a row (the items of a purchase) came whole, or with any `limit` the request named. And a projection could ask, from each item, for its purchase with its items: for a purchase of N items, N times N rows, each with what was asked of it — a product's image, for instance. One request by the least privileged role could make the database assemble an answer of any size.

## Decision

- **A collection follows the cap**: a `limit` above it is refused (`ProjectionList`, and the query builder for any other slice), and a collection without a limit that holds more rows than the cap is refused, not cut. The check costs no extra query: the aggregate is wrapped so that, past the cap, the database answers the count instead of the rows.
- **A collection is not asked again from inside one of its own elements**: a projection that reaches, through a to-one relation of an element, the collection that element came from (item → purchase → items) is refused.
- **A collection asked without criteria comes in the child's default order too** (it came in whatever order the database found the rows); with criteria, in the order they ask for. A child mapping that declares no ordering still has none.
- A page whose offset does not fit an `Int` is an empty page, with the real total — not the page that the overflow lands on.

## Consequences

- A purchase of more than 1000 items cannot be read with its items in one request: they are read from the items' own repository, in pages.
- A consumer of the framework that read large collections whole, or with a `limit` above 1000, gets a refusal (400 through REST).
- For a collection past the cap the database still counts that parent's rows; they are not sent.
