# 0112. The Store's reset tells every instance it can

- **Date:** 2026-12-24
- **Status:** Accepted. Amended by [0185](0185-the-backend-starts-in-the-reference-shape.md): the reset runs in `BusinessContext.configure`.

## Context

A review of 2026-12-24 found:

- The database reset (`DBReset.run`) emptied this instance's image cache (`ProductImageCache.clear`) and told no listener; the cache could tell the mesh of one product's change only. The backend runs the reset as it starts (`BusinessContext.start`, through `DBCreate`), before its mesh exists: there the other instances clear their caches anyway, since each takes the new connection of an instance that starts as one that may have missed something (`ClusterMesh`, `onMissed`). A reset run while the mesh is up would have told nobody.
- The reset wrote the price each seed item was paid, and did not check that the row took it.
- The migration log wrote its time as `Timestamp.from(Instant.now())`, which the driver turns into the JVM's local time. Every other instant of the schema is in UTC.
- `HomeKeys.purchasesPage` kept its read within `MAX_PURCHASES_PAGE`, but wrote any number into the address.
- Nothing tested that signing out from a screen inside the Home loads no page of purchases on the way out.
- `Defer.run` added each later failure to the first as suppressed. Two actions that throw the same exception made that call throw `IllegalArgumentException` (a throwable cannot suppress itself), which took the place of the failure. A transaction's `finish` and the login's undo had the same form.

## Decision

- **A reset tells the instances it can reach.** `ProductImageCache.changedAll()` drops every image and tells the listeners with no product (`null`). The mesh carries it as the image change `*` (`StoreCluster.ALL_IMAGES`), which another instance takes as a `clear`. A listener that fails is logged and does not keep the others from hearing it. The reset calls `changedAll`.
- The reset checks that each seed item took the price paid, as it checks each insert.
- The migration log writes its time in UTC (`LocalDateTime.now(ZoneOffset.UTC)`).
- `HomeKeys.purchasesPage` keeps the page within `MAX_PURCHASES_PAGE` when it writes the address too.
- `Defer.run`, a transaction's `finish` and the login's undo add a failure as suppressed only when it is not the one already thrown (on the JVM, a throwable cannot suppress itself).

## Consequences

- A reset at the backend's start reaches no listener: the mesh is made after it. The other instances clear their caches when this one connects to them (`onMissed`), so none serves an image of a product that is gone. A reset run while the mesh is up tells them through `*`.
- A migration step recorded before this change keeps the local time it was written with.
- `ProductImageCacheTest` covers `changedAll` and a listener that fails. `HomePurchasesPanelTest` covers the sign-out from a product screen (no page loaded, nobody signed in) and the page written within its limit. `DeferTest` covers the same failure from two actions.
