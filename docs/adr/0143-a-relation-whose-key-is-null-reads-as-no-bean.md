# 0143. A relation whose key is NULL reads as no bean, by either path

- **Date:** 2026-12-30
- **Status:** Accepted

## Context

A relation declared with `addBeanField` and a key (`{ key -> key.addI64("id") { it.PUBLISHER_ID } }`) is read in one of two ways. When the projection asks only for the key, the object is built from the row itself. When it asks for more, a subquery finds the associated row. With the foreign key column `NULL`, the subquery finds no row and leaves the field `null`, but the shortcut still built `{"id": null}`, and the reader made a bean whose every field was `null`. The same relation came back in two shapes, depending on the projection: a caller could not test a title without a publisher with `title.publisher == null`.

## Decision

The shortcut answers as the subquery: its JSON entry is `CASE WHEN` every column of the key `IS NULL` `THEN` a typed `NULL` `ELSE` the object `END`. A key of several columns names no row only when all of them are `NULL`; with one of them set, the object is built, with the others `null`. The test does not depend on the key's type (`IS NULL`); it is run for the key types the test tables hold (every `RelationKey` type but `addOdt` and `addDec`; `addTim` in the dates' test).

## Consequences

- A nullable relation (a title's publisher, an author's editor) reads as `null` when its key is `NULL`, whatever the projection. Code that tested the key of a bean of `null`s (`title.publisher?.id == null`) still reads the same; code that took a non-null bean for granted now meets `null`, as it already did through the subquery.
- The condition is in the SQL, so the reader keeps reading any object it gets; an object of `null`s chosen by a subquery (a row whose columns are all `NULL`) is still read as such.
- The Store's relations (an item's product and purchase, a purchase's user) have `NOT NULL` keys, and read as before.

## Alternatives considered

- **The reader drops an object whose keys are all `null`:** no change in the SQL, but it would also drop an object a subquery read from a real row, and the reader would have to know which entries are keys.
