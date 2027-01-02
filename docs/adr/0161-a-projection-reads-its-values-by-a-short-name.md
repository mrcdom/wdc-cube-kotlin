# 0161. A projection reads its values by a short name

- **Date:** 2026-12-30
- **Status:** Accepted

## Context

A projection is an entity whose non-null fields name what a query reads, written with the sentinel values of `ProjectionValues` (`framework-domain`, `br.com.wdc.framework.domain.projection`): `Product().apply { id = ProjectionValues.i64; name = ProjectionValues.str }`. The name is long for what a projection repeats once per field, so the Store's projections either began with a declaration of their own, `val pv = ProjectionValues` (each repository's `ownFieldsProjection`, some tests), or named the object in full on every field (the actions' implementations, the repositories' implementations, other tests).

## Decision

**`ProjectionValues` has a short name, the type alias `PV`**, in the same package:

```kotlin
import br.com.wdc.framework.domain.projection.PV

val projection = Purchase().apply {
    id = PV.i64
    buyDate = PV.instant
    items = PV.singletonList(PurchaseItem().apply { price = PV.f64 }, PurchaseItemCriteria(), limit = 10)
}
```

An alias of an object names the object itself, so `PV.i64` is `ProjectionValues.i64`, with no declaration in the method. The Store writes its projections so: the repositories' `ownFieldsProjection`, the actions' implementations, the repositories and the tests. `ProjectionValues` stays, for what names the object in full.

## Consequences

- No method declares the values before it projects.
- Code that names `ProjectionValues` keeps working; `PV` leaves `framework-domain`'s ABI dumps as they were (a type alias is resolved where it is used, and the dumps do not list it).

## Alternatives considered

- **An import alias in each file** (`import …ProjectionValues as PV`): the same reading, and one alias per file, each free to pick another name.
- **A top-level `val PV = ProjectionValues`**: the same reading, as a property holding the object rather than its name.
- **Importing the values one by one** (`import …ProjectionValues.i64`): `id = i64` reads well, but takes one import per value used, and a bare `str` or `i32` in a long method says nothing of where it comes from.
