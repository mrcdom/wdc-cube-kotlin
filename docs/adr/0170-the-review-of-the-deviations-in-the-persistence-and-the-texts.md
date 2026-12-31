# 0170. The review of the deviations, in the persistence and the texts

- **Date:** 2026-12-30
- **Status:** Accepted. Amends [0113](0113-small-choices-settled-by-the-better-form.md) (a delete of products removes the rows it read) and [0158](0158-an-update-sets-the-columns-whose-fields-changed.md) (`setIf`, and a change seen by `deepEquals`). Amended by [0177](0177-an-insert-writes-the-fields-it-carries.md): the inserts no longer go through the mapping; the product and the item take their price back through `RETURNING`, the purchase its date as written, and `insertForCheckout` shares the purchase's list of columns.

## Context

The review of [0169](0169-small-forms-settled-by-the-review-of-the-deviations.md) also weighed the persistence and the generator of the texts, and these forms did not pass:

- `fetch(criteria, offset = 0, limit = 0)` let `fetch(c, 10)` read as a limit of 10 while it skipped 10 rows.
- A criterion with a null in `>`, `>=`, `<`, `<=` or `BETWEEN` reached jOOQ, which wrote `> null` and matched no row, without saying the request was wrong.
- `ChangedColumns` set a column only when the value was not null, with no other condition, and compared only `ByteArray` by content.
- Deleting products read the ids and then deleted by the condition again, so a row that started to match in between was deleted without its image leaving the cache.
- The generated texts were one `mapOf` per language. On the JVM that is one static initializer, which stops compiling at a few thousand keys, and a library could not bring its own texts.

## Decision

- **`fetch(criteria)` or `fetch(criteria, offset, limit)`, with no form of two numbers.** The same holds for `fetchAndCount`.
- **A null in a comparison by order is refused** (`InvalidRequestException`, "criterion: GT needs a value").
- **`ChangedColumns.setIf(column, field, accepts[, convert])`** sets a column only when the predicate takes the value; `setIfNotNull` is its common case. A change is seen by `deepEquals`, so arrays of any type, nested ones too, compare by content.
- **A delete removes the rows it read.** On PostgreSQL, one `DELETE … RETURNING`; on H2, the ids read, then `WHERE ID IN (ids)`. The images of exactly those rows leave the cache.
- **The texts come in blocks loaded on demand.**
  - Each language's texts go in blocks of at most 256 keys (`BLOCK_KEYS`), each a nested object built the first time one of its keys is read, and found by a binary search over the first key of each block, so no platform's string hash decides it.
  - A catalog holds at most 10,000 keys (`MAX_KEYS`).
  - A library brings its own catalog (`withModuleOf(rootPackage, namespace)`), which the application adds with `Messages.add(catalog)`.
  - In TypeScript only the default language is in `messages.ts`. Each other language is in its own file, loaded with `loadLanguage(language)`, and a client in another language waits for it before it draws.

## Consequences

- A call `fetch(c, n)` no longer compiles, so whoever wrote it chooses what it meant.
- The inserts already gave back what the column kept, through the mapping (`insert(bean, projection)`). Tests now say so: an instant cut to the microsecond, a price rounded half a cent up. `insertForCheckout` still writes by hand, since its `ON CONFLICT (USERID, CHECKOUT_ID)` names a column the mapping does not have.
- The Store's texts were regenerated with no change to their accessors. The React client draws after `languageLoaded`.
