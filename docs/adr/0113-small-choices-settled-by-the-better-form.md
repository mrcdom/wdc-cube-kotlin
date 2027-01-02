# 0113. Small choices settled by the better form

- **Date:** 2026-12-24
- **Status:** Accepted; the rule that a product is deleted by its key is withdrawn by [ADR 0124](0124-a-repository-refuses-only-a-delete-that-names-no-row.md); its forms of the platform extended by [ADR 0117](0117-the-stores-small-forms-and-what-stays-as-it-is.md); the image cache is the product repository's since [0171](0171-the-presenters-run-the-actions-and-the-repository-keeps-the-images.md), its order and its limit of 200 as they were; a delete of products removes the rows it read since [0170](0170-the-review-of-the-deviations-in-the-persistence-and-the-texts.md); it adds forms to the lists of [0098](0098-what-the-platform-shapes-and-what-is-kept-on-purpose.md), which [0176](0176-what-the-platform-shapes-after-the-review-of-the-deviations.md) now holds; the item's insert writes its columns through `NewColumns` since [0177](0177-an-insert-writes-the-fields-it-carries.md), its price still by a subquery; amended by [0198](0198-what-a-presenter-keeps-for-itself-is-its-own-state.md) (`prop` no longer takes `sent`)

## Context

A review of 2026-12-24 found a set of small choices that had a better form, none of them forced by the platform:

- `ProductRepository.delete` took any criteria: a name or a price could pick, and delete, any set of products (one a purchase item names was refused by the foreign key).
- A purchase item's price was read in a `SELECT` of its own and then written by the generic insert (`JsonQuery.insert`): the price recorded was the one of a moment before the row, at the cost of one more read. An update of the price or of the product already took it by a subquery in the `UPDATE`.
- The image cache (`ProductImageCache`) dropped the image put in longest ago when full, however often it was asked for.
- The keys the Store keeps in the client's storage were constants of two classes (`StoreApplication.AUTH_TOKEN_KEY`, `HomePresenter.CART_KEY`).
- The migration runner found a migration's steps by reflection, by a name prefix and a number in it: a step misnamed was silently left out.
- The remote host told its message listeners (`RemoteApplicationRegistry.onMessage`, which feed the Store's `store_remote_messages_seconds`) that a message it refused (no handshake, a protocol or a key it does not take, no room for a session) was carried out, and told them nothing of an unreadable one.
- `CubeIntent` had no read of the query the address writes; a caller rebuilt it from `toString()`.
- The remote protocol had no specification of its own; its rules were spread over `architecture-react.md`, the ADRs and the conformance fixtures.

## Decision

- **A product is deleted by its key.** `ProductRepositoryImpl.delete` refuses criteria with no condition on `productId` (`InvalidRequestException`); the image of each product deleted leaves the cache by its id, as before.
- **An item's price is taken in its `INSERT`.** `PurchaseItemRepositoryImpl.insertRow` writes the row by hand, with the price as a subquery on the product, as the update already took it, and the price recorded read back through `RETURNING`. The item without a product is refused as before. One of a product that does not exist finds no price, and the required column refuses the row. The checkout refuses such an item before, with `PRODUCT_NOT_FOUND`.
- **The image cache drops the image asked for longest ago.** It is an access-ordered `LinkedHashMap` of at most 200 images, under one lock; a load that a change overtook is still not kept.
- **The storage keys are one object,** `StorageKeys` (`AUTH_TOKEN`, `CART`), in the presentation.
- **A migration lists its steps.** `Migration.steps()` returns them in order, each a name and its work (`Migration.step("step01_x") { … }`), and the runner runs that list. The step names, and so the migration log, are unchanged.
- **A message not carried out is reported as failed** to the message listeners: unreadable, refused, without room for its session, not made, or failed while answered. A drop while answering is routine; a message on a connection already replaced is not reported.
- **`CubeIntent.queryString`** reads the query as the address writes it, without the `?`.
- **The remote protocol has its specification,** [remote-protocol.md](../remote-protocol.md), checked against the host, the two clients and the fixtures.

### Forms of the platform, added to [ADR 0098](0098-what-the-platform-shapes-and-what-is-kept-on-purpose.md)

- **The address's values.** A name repeated in a query keeps every value in a list (`QueryStringParser`), and a parameter is set as any value, `setParameter(name, Any?)`, read back through the typed getters (`getParameterAsLong`, …), which take the first value of a list or of an array. The query as the address writes it is `CubeIntent.queryString`.
- **A navigation asked after a commit.** What runs once a navigation's composition is accepted (its listeners, the history, its effects) is a plain function, not a step of the navigation's coroutine. A navigation it asks for waits for the slot like any other (`waitingNavigation`); of those that wait, the last one goes on.
- **Work off the turn.** A `Delivery`'s call starts where the application launches it (`CubeApplication.startOffTurn`; by default a coroutine scope of its own), and its answer then waits for the turn.
- **Fields.** A field a remote view is never sent is declared `prop(initial, sent = false)`. A field is stamped again with `scope.touch(scope::x)`, and set without a stamp with `scope.setSilently(scope::x, value)`.
- **Writing a scope.** A scope writes itself (`Scope.write`, which returns what it wrote as `Written`). The scope class is built, and its events matched to their properties, by reflection only on the JVM (`DeclaredEvents`, `DeclaredProps`), for the generated contract. A scope's error is not read back from the wire: the host only writes it.

## Consequences

- A caller in process that deleted products by another criterion selects the ids first; no action deletes products.
- An item inserted from the repository directly, of a product that does not exist, is refused with a constraint's message (`InvalidRequestException`) rather than one naming the product.
- A new migration declares each step in `steps()`; a step method that is not listed does not run.
- The Store's remote message metric shows the refusals and the capacity misses as failures.
- `AbstractProductRepositoryTest`, `PurchaseItemPriceTest`, `ProductImageCacheTest`, `DispatcherHandshakeTest` and `CubeIntentAddressTest` cover these; `MigrationRunnerTest` and `SchemaMigrationTest` are adapted to `steps()`, and the 20 migrations keep their step names.
