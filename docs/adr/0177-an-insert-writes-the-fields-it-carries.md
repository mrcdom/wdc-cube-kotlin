# 0177. An insert writes the fields it carries

- **Date:** 2026-12-31
- **Status:** Accepted. Amends [0158](0158-an-update-sets-the-columns-whose-fields-changed.md) and [0167](0167-a-day-and-a-wall-clock-time-bind-with-no-zone-by-the-columns-type.md): an insert gets a list of its columns beside the update's, and is one of the writes that cut a value at its column's digits; `GenerateJooqSchema` gives the binary columns a binding of their own, beside the dates'. Removes `JsonQuery.insert`, which earlier records describe ([0113](0113-small-choices-settled-by-the-better-form.md), [0141](0141-queries-get-an-ambient-folded-text-counts-aggregates-and-joins.md), [0142](0142-a-mapping-reads-a-day-and-a-wall-clock-time-as-they-are.md), [0170](0170-the-review-of-the-deviations-in-the-persistence-and-the-texts.md)). Amended by [0178](0178-a-value-is-a-value-and-a-projection-a-shape.md): `put` and `setAll` refuse an expression given as a value.

## Context

An update is the list of its columns, through `ChangedColumns` ([0158](0158-an-update-sets-the-columns-whose-fields-changed.md)). An insert went through the read mapping: `JsonQuery.insert(bean, projection, onConflictDoNothing)` built the `INSERT` from the mapping's fields and read the row back through the fetch projection. On PostgreSQL that was one statement (`WITH … INSERT … RETURNING`); on H2 it was a plain `INSERT` run past jOOQ, on JDBC, followed by a `SELECT` by key. That path applied the data guard by hand and held the two round trips together outside a transaction.

That form had three costs:

- A column the mapping does not read could not be written through it. The user repository kept a second mapping only to write the login's key, and the checkout wrote its purchase by hand, since its `ON CONFLICT (USERID, CHECKOUT_ID)` names a column the mapping does not have.
- An insert and an update of the same entity were written in two ways: one by the mapping's fields, one by the repository's columns. A rule of a column (a price no number holds, an empty image, a password that is not a verifier) was said once in the update and again, another way, around the insert.
- The framework kept a second write path, with its own dialect hook (`JsonDialect.insertAndSelect`), its own handling of the guard, and tests of its own.

## Decision

- **`NewColumns`** (`framework-jooq`) is the insert's list of columns, the sibling of `ChangedColumns`. It is made with `NewColumns(dsl, table, bean, projection)` and takes one call per column, in a chain:
  - `set(column, field)` and `set(column, field, convert)` write a field when the projection marks it, or when there is no projection, and the bean gives it a value. The field is any function of the entity and is applied to the projection too, so a derived one works.
  - `setAll(field, columns)` writes one field in several columns.
  - A field left out leaves its column to its default (`DEFAULT`, or `NULL` when it has none).
  - `put(column, value)` and `putExpression(column, field)` are the repository's own: the key, a value from outside the bean, a subquery. The projection does not pick them, and a `null` in `put` leaves the column out. `setNull(column)` writes `NULL` into a column that has a default.
  - `marks(field)` says whether the projection marks a field; `carries(field)` says whether it goes in as it is (marked, and with a value).
  - Every value is bound with its column's type and cut at the digits the column keeps, as `ChangedColumns` binds its own. The statement goes through the `DSLContext`'s listeners, the data guard among them.
  - `execute()` runs the `INSERT` and answers the rows written. `insert()` hands jOOQ's step, for `returning(…)` and `onConflict(…)`.
- **A conversion gets the `null` too**, in `NewColumns` as in `ChangedColumns` ([0167](0167-a-day-and-a-wall-clock-time-bind-with-no-zone-by-the-columns-type.md)). It runs for each field the projection marks, or for every field with no projection, and so does the function of `setAll`. A `null` it gives leaves the column out, to its default. A `set` with no conversion is the identity, so it still writes only a value. A line of a repository's update, `set(EN_PRODUCT.PRICE, Product::price) { it?.let(DataGuard::decimal) }`, reads and works the same in its insert, and a conversion may give a required column its value for none (`{ it ?: "" }`).
- **A related key and a code are plain lambdas.** A field is a function of the entity, so a related key is the field `{ it.user?.id }`, and a code that keeps the `null` is the conversion `{ it?.name }`; the framework adds no helper for either. Applied to a projection, `{ it.user?.id }` gives the marker of the key when the relation marks its key (`User().apply { id = PV.i64 }`), and `null` when it marks no relation or a relation without its key, so the projection picks the column exactly when it marks the key. An entity that offers the key for other uses keeps its getter: the WDC Store writes `Purchase::userId` and `PurchaseItem::purchaseId`.
- **Bytes bind by `setBytes`, through the column's binding.** jOOQ binds a `byte[]` on H2 as a `Blob` it makes on the connection, and H2 keeps each such temporary value in the session until its `LOB_TIMEOUT` (five minutes by default) has passed. On a pooled connection, every image written held two copies of itself in memory that long. Once every insert went through jOOQ, the WDC Store's test suite ran out of its heap. The old H2 insert, on JDBC, had never made one. `Binary.BytesBinding` (`framework-jooq`) binds with `setBytes` and reads with `getBytes`, and `GenerateJooqSchema` gives it to every binary column (`VARBINARY`, `BINARY`, `BLOB` on H2, `BYTEA` on PostgreSQL), as it gives the `Zoneless` bindings to the dates. So every write over a generated column binds bytes so: `NewColumns`, `ChangedColumns`, and an insert, an update or a condition written by hand with jOOQ.
- **`JsonQuery.insert` is removed**, with what only it used: `JsonDialect.insertAndSelect`, the H2 path that inserted on JDBC and read the row back, and the read-back by the fetch projection. The mapping only reads. `JsonQuery.fields()` stays, for a tool over the mapping.
- **The WDC Store's inserts are lists of columns**:
  - The user's login goes in with its key through `setAll(User::userName, ::loginColumns)`, the same list its update uses; the second mapping is gone.
  - The product takes its price back through `insert().returning(PRICE)`, as the column keeps it.
  - The purchase is dated when recorded, and its date is `put` whatever the projection says; `insert` and `insertForCheckout` share one list of columns, the checkout's ending with `onConflict(USERID, CHECKOUT_ID).doNothing()`.
  - The item writes its price with `putExpression`, a subquery on the product, and takes back the price recorded through `RETURNING`. An item inserted alone honors its projection for the purchase and the quantity; the product and the price are written whatever it says.

## Consequences

- A repository's insert is the list of its columns, with no `if` per column. A rule of a column is said once and reads the same in the insert and the update.
- A column the mapping does not read is written like any other.
- The bean is no longer read back. It comes back with its key and with what the repository takes back on purpose. In the WDC Store, the product's and the item's price come through `RETURNING`, and the purchase's date is the one written, cut to the microsecond as a read gives it. A column default or a trigger's change reaches the bean only through a `returning` of its own.
- A relation the projection marks without its key no longer writes the foreign key, as in an update.
- A field the projection marks but the bean leaves `null` goes to its column's default, where the mapping's insert wrote `NULL`: a user inserted with its roles marked and none given gets the default role. `setNull(column)` writes `NULL` on purpose.
- A rule that sits in a conversion runs only for a field the projection marks. The user's login is checked inside `loginColumns`, so an insert whose projection leaves the login out is refused by the column (`NOT NULL`), not by the login's own message; the update has always been so.
- The mapping converted each value for its column (an `Instant` to its UTC wall-clock time, a `Double` through `DataGuard.decimal`, an enum by its code). `NewColumns`, like `ChangedColumns`, binds the value given, so a repository converts it in the list (`{ it?.let(DataGuard::decimal) }`, `{ it?.name }`).
- On H2, jOOQ renders `RETURNING` as `SELECT … FROM FINAL TABLE (INSERT …)`, which, failing a constraint in autocommit, keeps the row. Like every write, an insert that returns a column belongs in a transaction, and a failure there must roll the transaction back: one that catches the failure and commits keeps the row. The H2 path that held two round trips together is gone with `JsonQuery.insert`.
- **Breaking:** `JsonQuery.insert` and `JsonDialect.insertAndSelect` leave the public API of `framework-jooq` in 0.6.0, although 0.5.0 published them. A repository that delegated to `QUERY.insert(bean, projection)` lists its columns with `NewColumns`.
- `DataGuard.cut(value, column)` stays for a write that goes through neither list of columns.
- The jOOQ classes are regenerated: the WDC Store's `EN_PRODUCT.IMAGE` binds through `Binary.BytesBinding`. A binary column declared by hand, not by the generator, binds through jOOQ's own unless it names the binding, and on H2 still makes a temporary `Blob` for each write.

## Alternatives not chosen

- **Keep `JsonQuery.insert` beside `NewColumns`:** two ways to write an insert, and the second write path, with its dialect hook and its hand-applied guard, kept for repositories the framework itself no longer has.
- **One class for the insert and the update:** an update reads an old state and answers whether it set each column, while an insert reads none and leaves a `null` to the default. One class would have flags for which of the two it is.
- **Helpers for a related key and a code** (`keyOf(relation, key)`, `orNull(convert)`): in Kotlin each is a lambda of one line (`{ it.user?.id }`, `{ it?.name }`), and a helper would be a second name for it.
- **Read the row back through the mapping after a plain `INSERT`:** one more round trip on every insert, for columns few repositories want back; `returning` names the ones a repository does want.
- **Bind bytes by `setBytes` in the two lists of columns only:** a write made by hand over the same column would still make a `Blob` on H2. The column's binding covers every write.
- **A shorter `LOB_TIMEOUT` on H2:** the values would still be made and held, for less time, and the setting would be one more thing each H2 URL has to carry.
